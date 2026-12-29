package campus.trade;

import campus.account.AccountController;
import campus.common.*;
import campus.governance.GovernanceController;
import campus.market.MarketController;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;
import static campus.common.Support.*;

@Service
public class OrderControl {
    private final TradeMapper mapper;
    private final MarketController market;
    private final GovernanceController governance;
    private final AccountController accounts;
    private final TransactionTemplate tx;
    private final List<String> venues;

    public OrderControl(TradeMapper mapper, @Lazy MarketController market,
                        @Lazy GovernanceController governance, @Lazy AccountController accounts,
                        TransactionTemplate tx,
                        @Value("${campus.venues:图书馆南门,图书馆北门,图书馆门口,教学楼大厅,食堂门口,体育馆门口,校门口,学生中心,操场入口,宿舍楼下,校园广场}") String places) {
        this.mapper = mapper;
        this.market = market;
        this.governance = governance;
        this.accounts = accounts;
        this.tx = tx;
        venues = Arrays.stream(places.split(",")).map(String::strip).filter(v -> !v.isEmpty()).distinct().toList();
    }

    /** 直购在独立事务完成，议价时沿用持有商品和报价锁的事务。 */
    public Order place(PlaceCommand cmd) {
        field(cmd.productId != null && cmd.productId.matches("[a-zA-Z0-9_-]{1,32}"), "productId", "商品编号无效");
        field(cmd.priceVersion > 0, "priceVersion", "请刷新商品价格");
        require((cmd.offerId == null) == (cmd.roundNo == null), "STALE_VERSION", "请核实议价版本");
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            return create(cmd);
        }
        try {
            return tx.execute(t -> create(cmd));
        } catch (BizException | DuplicateKeyException race) {
            // 另一请求可能刚提交。只能在本次占用完全回滚后读取原记录。
            if (race instanceof BizException e && !"RESERVED".equals(e.code)) throw e;
            Order prior = tx.execute(t -> replay(cmd));
            if (prior != null) return prior;
            throw new BizException("RESERVED", "商品已被预订");
        }
    }

    private Order replay(PlaceCommand cmd) {
        Order existing = mapper.byKey(cmd.buyerId, cmd.requestKey);
        if (existing == null && cmd.offerId != null) existing = mapper.byOffer(cmd.offerId, cmd.roundNo);
        if (existing == null) return null;
        require(existing.sameTerms(cmd, mapper.snapshot(existing.orderId)), "REPLAY_CONFLICT", "本请求已用于其他成交条件");
        return existing;
    }

    private Order create(PlaceCommand cmd) {
        Order prior = replay(cmd);
        if (prior != null) return prior;
        cmd.product = market.reserve(cmd);
        cmd.createdAt = now();
        RuleAtOrder rule = mapper.rule(cmd.createdAt);
        require(rule != null && rule.payMinutes() > 0, "UNAVAILABLE", "暂未配置有效付款期限");
        cmd.payMinutes = rule.payMinutes();
        cmd.ruleVersionId = rule.ruleVersionId();
        Order o = Order.place(cmd);
        one(mapper.insertOrder(o));
        OrderSnapshot snapshot = new OrderSnapshot().capture(cmd.product, o.agreedFen);
        snapshot.orderId = o.orderId;
        one(mapper.insertSnapshot(snapshot));
        mapper.appendAudit("ORDER", o.orderId, "PENDING_PAYMENT", cmd.requestKey);
        notice(o, "ORDER", o.buyerId, o.sellerId);
        return o;
    }

    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> mine(String side) {
        String userId = actor();
        field("buy".equals(side) || "sell".equals(side), "side", "请选择买入或卖出");
        return mapper.mine(userId, side);
    }

    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> findOrder(String id) {
        actor();
        Map<String,Object> detail = mapper.findOrder(id);
        detail.put("venues", venues);
        return detail;
    }

    Order lock(String id) {
        Order o = mapper.lockOrder(id);
        require(o != null, "FORBIDDEN", "当前账号无权操作此订单");
        o.locked = governance.isLocked(id);
        return o;
    }

    private Order meetingOrder(String id) {
        Order o = lock(id);
        require(o.participant(actor()), "FORBIDDEN", "仅订单双方可操作");
        require(!o.locked, "LOCKED", "纠纷处理中，暂不能变更预约");
        require(o.acceptsMeeting(), "CONFLICT", "当前订单不再接受预约变更");
        return o;
    }

    @Transactional
    public Meeting proposeMeeting(MeetCommand cmd) {
        Order o = meetingOrder(cmd.orderId());
        field(cmd.venue() != null && cmd.venue().length() <= 128 && venues.contains(cmd.venue()),
                "venue", "请选择校内公共地点");
        int version = mapper.nextMeetingVersion(o.orderId);
        require(version > 0, "CONFLICT", "请先处理待确认的预约");
        var proposal = Meeting.propose(new MeetCommand(o.orderId, cmd.venue(), cmd.scheduledAt(), version, actor()));
        saveMeeting(o, proposal);
        return proposal;
    }

    @Transactional
    public Meeting confirmMeeting(String meetingId, int version) {
        return respondMeeting(new MeetingAction(meetingId, version, "CONFIRM"));
    }

    @Transactional
    public Meeting respondMeeting(MeetingAction cmd) {
        Meeting ref = mapper.meeting(cmd.meetingId());
        require(ref != null, "FORBIDDEN", "无权操作该预约");
        Order o = meetingOrder(ref.orderId);
        Meeting m = mapper.meeting(cmd.meetingId());
        MeetingState expected = "CANCEL".equals(cmd.action()) ? MeetingState.CONFIRMED : MeetingState.PENDING;
        if (m.version != cmd.version() || m.status != expected) {
            int current = mapper.currentMeetingVersion(o.orderId, expected);
            String label = expected == MeetingState.CONFIRMED ? "已确认的预约" : "待确认的提议";
            if (current == 0 && expected == MeetingState.PENDING) {
                current = mapper.currentMeetingVersion(o.orderId, MeetingState.CONFIRMED);
                if (current > 0) label = "已确认的预约";
            }
            String message = current > 0 ? "当前" + label + "为第 " + current + " 版，请核对后再提交"
                    : "当前没有" + label + "，请刷新查看预约记录";
            throw new BizException("STALE_VERSION", message, "version");
        }
        switch (cmd.action()) {
            case "CONFIRM" -> {
                Meeting old = mapper.confirmed(o.orderId);
                m.confirm(actor());
                if (old != null) {
                    // 已在内存中验证新版。先写旧版以释放唯一确认位置，失败一起回滚。
                    old.replace(m);
                    one(mapper.saveMeeting(old));
                }
            }
            case "REJECT" -> m.reject(actor());
            case "WITHDRAW" -> m.withdraw(actor());
            case "CANCEL" -> m.cancel(actor());
            default -> throw new BizException("INVALID_FIELD", "请选择有效的预约操作", "action");
        }
        saveMeeting(o, m);
        return m;
    }

    private void saveMeeting(Order o, Meeting m) {
        one(mapper.saveMeeting(m));
        mapper.appendAudit("MEETING", m.meetingId, m.status.name(), o.orderId);
        notice(o, "MEETING", o.buyerId.equals(actor()) ? o.sellerId : o.buyerId);
    }

    /** 与裁决生效共用订单锁和事务。保留各版内容及未确认提议作为历史证据。 */
    void cancelConfirmedMeeting(Order o) {
        Meeting m = mapper.confirmed(o.orderId);
        if (m == null) return;
        m.cancelWithOrder(o);
        one(mapper.saveMeeting(m));
        mapper.appendAudit("MEETING", m.meetingId, m.status.name(), o.orderId);
        notice(o, "MEETING", o.buyerId, o.sellerId);
    }

    @Transactional
    public Order registerDelivery(String id) {
        Order o = lock(id);
        boolean initial = o.deliveredAt == null;
        o.registerDelivery(actor());
        if (initial) {
            save(o, "DELIVERED", requestId());
            notice(o, "ORDER", o.buyerId);
        }
        return o;
    }

    @Transactional
    public Order confirmReceipt(String id) {
        Order o = lock(id);
        boolean initial = o.status != OrderState.COMPLETED;
        o.complete(actor());
        if (initial) {
            market.markSold(o.productId, id);
            save(o, "COMPLETED", requestId());
            notice(o, "ORDER", o.buyerId, o.sellerId);
            governance.checkRisk(new TradeEvent(id("N"), o.buyerId, "COMPLETED", o.orderId, o.completedAt));
        }
        return o;
    }

    @Transactional
    public Order cancelUnpaid(String id, String reason) {
        Order o = lock(id);
        if ("BUYER".equals(reason)) {
            require(o.buyerId.equals(actor()), "FORBIDDEN", "仅买家可取消订单");
        }
        if (o.status == OrderState.CANCELLED) return o;
        require(mapper.accepted(id) == null, "CONFLICT", "订单已付款");
        require(mapper.pending(id) == null, "PENDING", "付款结果确认中，请先查询原尝试");
        o.cancelUnpaid(reason);
        releaseCancelled(o, requestId() == null ? id : requestId());
        return o;
    }

    void releaseCancelled(Order o, String source) {
        market.release(o.productId, o.orderId);
        save(o, "CANCELLED_" + o.cancelReason, source);
        notice(o, "ORDER", o.buyerId, o.sellerId);
        if (o.cancelReason == CancelReason.BUYER) {
            governance.checkRisk(new TradeEvent(id("N"), o.buyerId, "BUYER", o.orderId, o.cancelledAt));
        }
    }

    void save(Order o, String action, String source) {
        one(mapper.saveOrder(o));
        mapper.appendAudit("ORDER", o.orderId, action, source);
    }

    void notice(Order o, String type, String... users) {
        String eventId = id("N");
        for (String receiver : users) accounts.emit(new TradeEvent(eventId, receiver, type, o.orderId));
    }

    static void one(int count) {
        require(count == 1, "CONFLICT", "数据已变化，请刷新查看");
    }
}
