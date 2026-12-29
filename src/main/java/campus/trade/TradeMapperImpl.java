package campus.trade;

import campus.common.*;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;

import static campus.common.Support.*;

@Repository
public class TradeMapperImpl implements TradeMapper {
    private final DbExecutor db;
    private final Pages pages;
    private final Audit audit;

    public TradeMapperImpl(DbExecutor db, Pages pages, Audit audit) {
        this.db = db;
        this.pages = pages;
        this.audit = audit;
    }

    public Order lockOrder(String id) {
        String product = db.selectOne("Trade.productOfOrder", id);
        if (product == null) return null;
        // 先定位商品，再锁商品和订单。查单、交付及仲裁保持同一锁序。
        db.selectOne("Trade.lockProduct", product);
        Order order = db.selectOne("Trade.lockOrder", id);
        if (order != null) order.expectedStatus = order.status;
        return order;
    }

    public Order byKey(String buyerId, String requestKey) {
        return db.selectOne("Trade.byKey", map("buyer", buyerId, "key", requestKey));
    }
    public Order byOffer(String offerId, int roundNo) {
        return db.selectOne("Trade.byOffer", map("offer", offerId, "round", roundNo));
    }
    public Order order(String id) { return db.selectOne("Trade.order", id); }
    public int insertOrder(Order o) { return db.insert("Trade.insertOrder", o); }
    public int saveOrder(Order o) { return db.update("Trade.saveOrder", o); }
    public int insertSnapshot(OrderSnapshot snapshot) { return db.insert("Trade.insertSnapshot", snapshot); }
    public OrderSnapshot snapshot(String id) { return db.selectOne("Trade.snapshot", id); }
    public RuleAtOrder rule(Instant createdAt) { return db.selectOne("Trade.rule", createdAt); }

    public Map<String,Object> mine(String userId, String side) {
        var filter = map("userId", userId, "side", side);
        List<String> ids = db.selectList("Trade.mine", filter);
        Map<String,Object> result = pages.page("orders/" + userId + "/" + side, ids, value -> value);
        List<?> selected = (List<?>) result.get("items");
        if (!selected.isEmpty()) {
            filter.put("ids", selected);
            List<Map<String,Object>> rows = db.selectList("Trade.myPage", filter);
            rows.forEach(this::format);
            result.put("items", rows);
        }
        return result;
    }

    public Map<String,Object> findOrder(String id) {
        var args = map("id", id, "actor", actor());
        Map<String,Object> info = db.selectOne("Trade.findOrder", args);
        require(info != null, "FORBIDDEN", "当前账号无权查看此订单");
        format(info);
        info.put("caseId", db.selectOne("Trade.caseId", id));
        info.put("locked", info.get("caseId") != null);
        info.put("conversationId", db.selectOne("Trade.chat", id));
        info.put("meetings", details("Trade.meetings", id));
        info.put("attempts", details("Trade.attempts", id));
        info.put("refunds", details("Trade.refunds", id));
        var reviews = details("Trade.reviews", id);
        info.put("reviews", reviews);
        info.put("reviewEnabled", "COMPLETED".equals(info.get("status"))
                && reviews.stream().noneMatch(r -> actor().equals(r.get("reviewerId"))));
        return info;
    }

    public Map<String,Object> caseSnapshot(String id) {
        Map<String,Object> info = db.selectOne("Trade.caseSnapshot", id);
        if (info != null) format(info);
        return info;
    }

    private List<Map<String,Object>> details(String key, String id) {
        List<Map<String,Object>> rows = db.selectList(key, id);
        for (var row : rows) {
            utc(row);
            if (row.get("accepted") instanceof Number n) row.put("accepted", n.intValue() != 0);
        }
        return rows;
    }

    private void format(Map<String,Object> row) {
        utc(row);
        row.put("imageRefs", ImageRefsHandler.parse((String) row.get("imageRefs")));
        row.put("serverTime", now());
    }

    private static void utc(Map<String,Object> row) {
        row.replaceAll((k, v) -> v instanceof LocalDateTime date ? date.toInstant(ZoneOffset.UTC)
                : v instanceof Timestamp ts ? ts.toInstant() : v);
    }

    public Meeting meeting(String id) { return db.selectOne("Trade.meeting", id); }
    public Meeting confirmed(String id) { return db.selectOne("Trade.confirmed", id); }
    public int nextMeetingVersion(String id) { return db.selectOne("Trade.nextMeetingVersion", id); }
    public int currentMeetingVersion(String id, MeetingState state) {
        return db.selectOne("Trade.currentMeetingVersion", map("id", id, "status", state.name()));
    }
    public int saveMeeting(Meeting m) {
        return m.expectedStatus == null ? db.insert("Trade.insertMeeting", m) : db.update("Trade.saveMeeting", m);
    }

    public PaymentAttempt byRequest(String orderId, String requestKey) {
        return db.selectOne("Trade.byRequest", map("id", orderId, "key", requestKey));
    }
    public PaymentAttempt attempt(String id) { return db.selectOne("Trade.attempt", id); }
    public PaymentAttempt lockAttempt(String id) {
        PaymentAttempt p = db.selectOne("Trade.lockAttempt", id);
        if (p != null) p.expectedStatus = p.status;
        return p;
    }
    public PaymentAttempt pending(String id) { return db.selectOne("Trade.pending", id); }
    public PaymentAttempt accepted(String id) { return db.selectOne("Trade.accepted", id); }
    public int insertAttempt(PaymentAttempt p) { return db.insert("Trade.insertAttempt", p); }
    public int saveAttempt(PaymentAttempt p) { return db.update("Trade.saveAttempt", p); }
    public String paymentOrder(String id) { return db.selectOne("Trade.paymentOrder", id); }

    public String cancellationDecision(String orderId, String caseId) {
        return db.selectOne("Trade.cancellationDecision", map("id", orderId, "caseId", caseId));
    }
    public Refund bySerial(String serial) { return db.selectOne("Trade.bySerial", serial); }
    public Refund refund(String id) { return db.selectOne("Trade.refund", id); }
    public Refund lockRefund(String id) {
        Refund refund = db.selectOne("Trade.lockRefund", id);
        if (refund != null) refund.expectedStatus = refund.status;
        return refund;
    }
    public int insertRefund(Refund r) { return db.insert("Trade.insertRefund", r); }
    public int saveRefund(Refund r) { return db.update("Trade.saveRefund", r); }

    public List<String> due(String task) {
        return switch (task) {
            case "orders" -> db.selectList("Trade.expiredOrders", now());
            case "payments" -> db.selectList("Trade.paymentsToCheck", now().minusSeconds(3));
            case "refunds" -> db.selectList("Trade.refundsToCheck", now().minusSeconds(3));
            default -> throw new IllegalArgumentException("未知恢复任务");
        };
    }

    public Map<String,Object> summary(StatisticsQuery q) { return db.selectOne("Trade.summary", q); }
    public List<Map<String,Object>> categories(StatisticsQuery q) { return db.selectList("Trade.categories", q); }
    public void appendAudit(String type, String objectId, String action, String source) {
        audit.log(type, objectId, action, source);
    }
}
