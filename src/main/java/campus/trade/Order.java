package campus.trade;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

import static campus.common.Support.*;
import static campus.trade.OrderState.*;

/** 一笔交易。履约锁独立于主状态，获取订单行锁后再装载。 */
public final class Order {
    public String orderId, productId, requestKey, buyerId, sellerId, offerId, ruleVersionId;
    public Integer roundNo;
    public long agreedFen;
    public Instant createdAt, payDeadline, deliveredAt, completedAt, cancelledAt;
    public CancelReason cancelReason;
    public OrderState status;

    boolean locked;
    OrderState expectedStatus;

    static Order place(PlaceCommand cmd) {
        Order o = new Order();
        o.orderId = id("O");
        o.productId = cmd.productId;
        o.buyerId = cmd.buyerId;
        o.sellerId = cmd.product.sellerId;
        require(!o.sellerId.equals(o.buyerId), "CONFLICT", "不能购买本人发布的商品");
        o.requestKey = cmd.requestKey;
        o.offerId = cmd.offerId;
        o.roundNo = cmd.roundNo;
        o.agreedFen = cmd.offerId == null ? cmd.product.priceFen : cmd.product.agreedFen;
        require(o.agreedFen > 0 && o.agreedFen <= cmd.product.priceFen,
                "AMOUNT_MISMATCH", "成交金额与商品标价不一致");
        o.createdAt = cmd.createdAt;
        o.payDeadline = o.createdAt.plus(cmd.payMinutes, ChronoUnit.MINUTES);
        o.ruleVersionId = cmd.ruleVersionId;
        o.status = PENDING_PAYMENT;
        return o;
    }

    boolean participant(String userId) {
        return sellerId.equals(userId) || buyerId.equals(userId);
    }

    boolean sameTerms(PlaceCommand cmd, OrderSnapshot snapshot) {
        return buyerId.equals(cmd.buyerId) && productId.equals(cmd.productId)
                && Objects.equals(offerId, cmd.offerId) && Objects.equals(roundNo, cmd.roundNo)
                && snapshot.priceVersion == cmd.priceVersion;
    }

    void recordPayment(PaymentAttempt p) {
        require(status == PENDING_PAYMENT && orderId.equals(p.orderId)
                && agreedFen == p.amountFen && p.status == PaymentAttemptState.SUCCESS
                && p.paidAt.isBefore(payDeadline), "CONFLICT", "该笔付款无法用于当前订单");
        p.accepted = true;
        status = PENDING_DELIVERY;
    }

    void cancelUnpaid(String reason) {
        require(status == PENDING_PAYMENT, "CONFLICT", "仅可取消未付款订单");
        cancelledAt = now();
        cancelReason = cancelledAt.isBefore(payDeadline) ? CancelReason.BUYER : CancelReason.TIMEOUT;
        require(cancelReason == CancelReason.TIMEOUT || "BUYER".equals(reason),
                "CONFLICT", "尚未到达付款截止时间");
        status = CANCELLED;
    }

    void registerDelivery(String seller) {
        require(sellerId.equals(seller), "FORBIDDEN", "仅卖家可登记交付");
        require(!locked, "LOCKED", "纠纷处理中，暂不能登记交付");
        require(status == PENDING_DELIVERY, "CONFLICT", "订单不在待交付状态");
        if (deliveredAt == null) deliveredAt = now();
    }

    void complete(String buyer) {
        require(buyerId.equals(buyer), "FORBIDDEN", "仅买家可确认收货");
        if (status == COMPLETED) return;
        require(!locked, "LOCKED", "纠纷处理中，暂不能确认收货");
        require(status == PENDING_DELIVERY && deliveredAt != null, "CONFLICT", "请等待卖家登记交付");
        completedAt = now();
        status = COMPLETED;
    }

    void requestCancellation(String caseId) {
        require(locked && caseId != null && status == PENDING_DELIVERY,
                "CONFLICT", "本单没有可执行的取消裁决");
        status = CANCELLING;
    }

    void finishCancellation(Refund refund) {
        require(status == CANCELLING && refund.status == RefundState.SUCCESS
                && orderId.equals(refund.orderId) && refund.amountFen == agreedFen
                && refund.resolutionId != null && "DECISION".equals(refund.reason),
                "CONFLICT", "原付款尚未完成裁决退款");
        status = CANCELLED;
        cancelledAt = now();
        cancelReason = CancelReason.DECISION;
    }

    boolean acceptsMeeting() {
        return status == PENDING_DELIVERY && deliveredAt == null && !locked;
    }
}
