package campus.market;

import campus.account.AccountController;
import campus.common.*;
import campus.trade.Order;
import campus.trade.PlaceCommand;
import campus.trade.TradeController;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import static campus.common.Support.*;

record OfferCommand(String productId, Integer priceVersion, Long amountFen, Integer roundNo, String action, String offerId) {}
record AcceptCommand(Integer roundNo, String requestKey, String offerId) {}

@Service
class BargainControl {
    private final MarketMapper mapper;
    private final AccountController account;
    private final TradeController trade;

    BargainControl(MarketMapper mapper, @Lazy AccountController account, @Lazy TradeController trade) {
        this.mapper = mapper;
        this.account = account;
        this.trade = trade;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public BargainOffer makeOffer(OfferCommand cmd) {
        String actorId = actor();
        ListingDraft.text(cmd.productId(), "productId", 32);
        field(cmd.priceVersion() != null && cmd.priceVersion() >= 1, "priceVersion", "请提交当前标价版本");
        Product p = mapper.lockProduct(cmd.productId());
        require(!p.sellerId.equals(actorId), "FORBIDDEN", "不能给自己的商品报价");
        p.checkAvailable();
        p.checkVersion(cmd.priceVersion());
        require(mapper.openOffers(p.productId).stream().noneMatch(item -> item.buyerId.equals(actorId)),
                "CONFLICT", "请先处理已有议价");

        BargainOffer offer = new BargainOffer();
        offer.offerId = id("B");
        offer.buyerId = actorId;
        offer.sellerId = p.sellerId;
        offer.productId = p.productId;
        offer.priceVersion = p.priceVersion;
        offer.open(round(offer, p, cmd.amountFen()));
        save(offer);
        mapper.appendRound(offer.current);
        notifyOther(offer);
        return offer;
    }

    private OfferRound round(BargainOffer offer, Product p, Long amount) {
        field(amount != null, "amountFen", "请输入报价");
        var round = new OfferRound(offer.activeRoundNo + 1, actor(), amount, now(), offer.offerId);
        field(round.validateAmount(p.priceFen), "amountFen", "报价须为正数且不高于标价");
        return round;
    }

    private void notifyOther(BargainOffer offer) {
        String recipient = actor().equals(offer.buyerId) ? offer.sellerId : offer.buyerId;
        account.emit(new TradeEvent(id("N"), recipient, "OFFER", offer.offerId));
    }

    private record Locked(Product product, BargainOffer offer) {}

    private Locked lock(String offerId, Integer roundNo) {
        String actorId = actor();
        field(roundNo != null && roundNo > 0, "roundNo", "请提交当前轮次");
        String productId = mapper.offerProduct(offerId);
        require(productId != null, "CONFLICT", "议价不存在");
        Product p = mapper.lockProduct(productId);
        BargainOffer offer = mapper.lockOffer(offerId);
        require(actorId.equals(offer.buyerId) || actorId.equals(p.sellerId), "FORBIDDEN", "不能访问他人议价");
        if(offer.activeRoundNo != roundNo) throw new BizException("STALE_VERSION", "当前为第 " + offer.activeRoundNo + " 轮，请重新核对", "roundNo");
        offer.checkRecipient(actorId);
        return new Locked(p, offer);
    }

    private void check(Locked locked, int roundNo) {
        Product p = locked.product();
        p.checkAvailable();
        p.checkVersion(locked.offer().priceVersion);
        require(locked.offer().checkActive(roundNo, p.priceVersion), "CONFLICT", "议价已结束，请重新核对");
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Order acceptActiveOffer(AcceptCommand cmd) {
        String key = cmd.requestKey();
        field(key != null && key.equals(requestId()), "requestKey", "请求号不一致");
        var locked = lock(cmd.offerId(), cmd.roundNo());
        var offer = locked.offer();
        PlaceCommand order = new PlaceCommand(offer.productId, offer.priceVersion, key, offer.buyerId,
                offer.offerId, offer.activeRoundNo);
        // 仅允许同一轮的原接收方查回原单，不因已售、改价或退款而创建新单。
        if (offer.status == BargainOfferState.ACCEPTED) return trade.placeFromOffer(order);
        check(locked, cmd.roundNo());
        Order placed = trade.placeFromOffer(order);
        require(offer.offerId.equals(placed.offerId) && cmd.roundNo().equals(placed.roundNo)
                && placed.agreedFen == offer.current.amountFen(), "CONFLICT", "成交条件与报价不符");
        offer.accept(cmd.roundNo());
        save(offer);
        notifyOther(offer);
        return placed;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public BargainOffer respond(OfferCommand cmd) {
        var locked = lock(cmd.offerId(), cmd.roundNo());
        var offer = locked.offer();
        check(locked, cmd.roundNo());
        if ("REJECT".equals(cmd.action())) {
            offer.reject(actor());
        } else {
            field("COUNTER".equals(cmd.action()), "action", "请选择还价或拒绝");
            offer.counter(round(offer, locked.product(), cmd.amountFen()));
            mapper.appendRound(offer.current);
        }
        save(offer);
        notifyOther(offer);
        return offer;
    }

    private void save(BargainOffer offer) {
        require(mapper.saveOffer(offer) == 1, "CONFLICT", "议价状态已变，请重新核对");
    }

    void invalidateAll(String productId, String excluded, String reason) {
        for (BargainOffer offer : mapper.openOffers(productId)) {
            if (offer.offerId.equals(excluded)) continue;
            offer.invalidate(reason);
            save(offer);
            account.emit(new TradeEvent(id("N"), offer.buyerId, "OFFER", offer.offerId));
        }
    }

    /** 直购与接受报价必须走同一条占用路径。此方法不会再次进入建单入口。 */
    Product reserve(PlaceCommand cmd) {
        Product p = mapper.lockProduct(cmd.productId);
        require(!p.sellerId.equals(cmd.buyerId), "CONFLICT", "不能购买本人商品");
        p.checkAvailable();
        p.checkVersion(cmd.priceVersion);
        p.agreedFen = p.priceFen;
        if (cmd.offerId != null) {
            var offer = mapper.lockOffer(cmd.offerId);
            require(offer.productId.equals(p.productId) && offer.buyerId.equals(cmd.buyerId)
                    && cmd.roundNo != null && offer.checkActive(cmd.roundNo, p.priceVersion)
                    && offer.current.validateAmount(p.priceFen), "STALE_VERSION", "议价轮次已失效");
            offer.checkRecipient(actor());
            p.agreedFen = offer.current.amountFen();
        } else {
            require(cmd.buyerId.equals(actor()) && cmd.roundNo == null, "FORBIDDEN", "直购身份无效");
        }
        require(p.reserve(cmd.priceVersion) && mapper.saveProduct(p) == 1, "RESERVED", "商品已被预订");
        p.imageRefs = mapper.imageRefs(p.productId);
        invalidateAll(p.productId, cmd.offerId, "已占用");
        return p;
    }
}
