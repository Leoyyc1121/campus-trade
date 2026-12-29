package campus.trade;

import java.time.Instant;
import java.util.List;
import java.util.Map;

interface TradeMapper {
    Order lockOrder(String id);
    Order byKey(String buyerId, String requestKey);
    Order byOffer(String offerId, int roundNo);
    Order order(String id);
    int insertOrder(Order o);
    int saveOrder(Order o);
    int insertSnapshot(OrderSnapshot snapshot);
    OrderSnapshot snapshot(String id);
    RuleAtOrder rule(Instant createdAt);

    Map<String, Object> mine(String userId, String side);
    Map<String, Object> findOrder(String id);
    Map<String, Object> caseSnapshot(String id);
    Meeting meeting(String id);
    Meeting confirmed(String orderId);
    int nextMeetingVersion(String orderId);
    int currentMeetingVersion(String orderId, MeetingState state);
    int saveMeeting(Meeting meeting);

    PaymentAttempt byRequest(String orderId, String requestKey);
    PaymentAttempt attempt(String attemptId);
    PaymentAttempt lockAttempt(String attemptId);
    PaymentAttempt pending(String orderId);
    PaymentAttempt accepted(String orderId);
    int insertAttempt(PaymentAttempt p);
    int saveAttempt(PaymentAttempt p);
    String paymentOrder(String id);

    String cancellationDecision(String orderId, String caseId);
    Refund bySerial(String serial);
    Refund refund(String refundId);
    Refund lockRefund(String refundId);
    int insertRefund(Refund r);
    int saveRefund(Refund r);

    List<String> due(String task);
    Map<String, Object> summary(StatisticsQuery q);
    List<Map<String, Object>> categories(StatisticsQuery q);
    void appendAudit(String objectType, String id, String action, String source);
}

record RuleAtOrder(String ruleVersionId, int payMinutes) {}
