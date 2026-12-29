package campus.trade;

import java.time.Instant;
import static campus.common.Support.*;

record PayReply(String orderId, String attemptId, Long amountFen, String result,
                String serial, Instant paidAt, Instant resultAt) {}

final class PaymentAttempt {
    String orderId, attemptId, gatewaySerial, requestKey;
    Instant startedAt, paidAt;
    long amountFen;
    boolean accepted;
    PaymentAttemptState status, expectedStatus;

    PaymentAttempt start(Order order) {
        orderId = order.orderId;
        attemptId = id("A");
        amountFen = order.agreedFen;
        requestKey = requestId();
        startedAt = now();
        require(order.status == OrderState.PENDING_PAYMENT && startedAt.isBefore(order.payDeadline),
                "CONFLICT", "不在付款期限内，请刷新订单");
        status = PaymentAttemptState.STARTED;
        return this;
    }

    void markPending() {
        if (status == PaymentAttemptState.STARTED) status = PaymentAttemptState.PENDING;
    }

    boolean verifyResult(PayReply reply) {
        if (!orderId.equals(reply.orderId()) || !attemptId.equals(reply.attemptId())
                || reply.amountFen() == null || amountFen != reply.amountFen()) return false;
        if ("PENDING".equals(reply.result()) || "FAILED".equals(reply.result())) return true;
        return "SUCCESS".equals(reply.result()) && reply.serial() != null
                && !reply.serial().isBlank() && reply.serial().length() <= 64
                && reply.paidAt() != null && !reply.paidAt().isBefore(startedAt)
                && !reply.paidAt().isAfter(now().plusSeconds(2))
                && reply.resultAt() != null && !reply.resultAt().isBefore(reply.paidAt());
    }

    void recordSuccess(PayReply reply) {
        gatewaySerial = reply.serial();
        paidAt = reply.paidAt();
        status = PaymentAttemptState.SUCCESS;
    }

    void recordFailure() {
        if (status != PaymentAttemptState.SUCCESS) status = PaymentAttemptState.FAILED;
    }

    boolean pending() {
        return status == PaymentAttemptState.PENDING || status == PaymentAttemptState.STARTED;
    }
}
