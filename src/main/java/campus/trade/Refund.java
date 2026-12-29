package campus.trade;

import java.time.Instant;
import static campus.common.Support.*;

record RefundReply(String orderId, String originalSerial, String refundId,
                   Long amountFen, String result, String refundSerial, Instant refundedAt) {}

public final class Refund {
    public String refundId, orderId, originalSerial, attemptId, refundSerial, reason, resolutionId;
    public Instant requestedAt, refundedAt;
    public long amountFen;
    public RefundState status;
    RefundState expectedStatus;
    String failureReason;

    static Refund request(PaymentAttempt attempt) {
        require(attempt.status == PaymentAttemptState.SUCCESS && attempt.gatewaySerial != null,
                "CONFLICT", "未核实原支付流水");
        Refund r = new Refund();
        r.refundId = id("F");
        r.attemptId = attempt.attemptId;
        r.orderId = attempt.orderId;
        r.amountFen = attempt.amountFen;
        r.originalSerial = attempt.gatewaySerial;
        r.status = RefundState.CREATED;
        r.requestedAt = now();
        return r;
    }

    void markPending() {
        if (status != RefundState.SUCCESS) status = RefundState.PENDING;
    }

    void markFailed(String reason) {
        failureReason = reason;
        status = RefundState.FAILED;
    }

    void retry() {
        require(status == RefundState.FAILED, "CONFLICT", "只有已明确失败的退款可重试");
        markPending();
    }

    boolean matches(RefundReply reply) {
        return orderId.equals(reply.orderId()) && originalSerial.equals(reply.originalSerial())
                && refundId.equals(reply.refundId()) && reply.amountFen() != null
                && amountFen == reply.amountFen();
    }

    void confirm(RefundReply reply) {
        if (status == RefundState.SUCCESS) return;
        require(matches(reply) && "SUCCESS".equals(reply.result()) && reply.refundSerial() != null
                && !reply.refundSerial().isBlank() && reply.refundSerial().length() <= 64
                && reply.refundedAt() != null && !reply.refundedAt().isAfter(now().plusSeconds(2)),
                "CONFLICT", "未核实全额退款流水");
        refundSerial = reply.refundSerial();
        refundedAt = reply.refundedAt();
        status = RefundState.SUCCESS;
    }
}
