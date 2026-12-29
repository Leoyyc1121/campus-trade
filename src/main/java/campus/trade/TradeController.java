package campus.trade;

import campus.common.*;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import static campus.common.Support.*;

/** API-24 至 API-34。身份、价格、服务端时刻及裁决归属均不能由浏览器指定。 */
@RestController
@RequestMapping("/api/v1")
public class TradeController {
    private final OrderControl orders;
    private final PaymentControl payment;
    private final TradeMapper mapper;

    public TradeController(OrderControl orders, PaymentControl payment, TradeMapper mapper) {
        this.orders = orders;
        this.payment = payment;
        this.mapper = mapper;
    }

    @PostMapping("/orders")
    public ApiResult place(@RequestBody PlaceCommand.DirectPurchase input) {
        field(input.priceVersion() != null && input.priceVersion() > 0, "priceVersion", "请重新确认商品价格");
        Order o = orders.place(new PlaceCommand(input.productId(), input.priceVersion(),
                requestId(), actor(), null, null));
        return ApiResult.ok(map("orderId", o.orderId, "agreedFen", o.agreedFen, "status", o.status,
                "payDeadline", o.payDeadline));
    }

    @GetMapping("/me/orders")
    public ApiResult listOrders(@RequestParam(defaultValue="buy") String side) {
        return ApiResult.ok(orders.mine(side));
    }

    @GetMapping("/orders/{id}")
    public ApiResult getOrder(@PathVariable String id) {
        return ApiResult.ok(orders.findOrder(id));
    }

    @PostMapping("/orders/{id}/cancel")
    public ApiResult cancel(@PathVariable String id, HttpServletResponse response) {
        var p = payment.beforeCancel(id);
        if (p != null && p.pending()) return paymentResult(p, response);
        Order o = orders.cancelUnpaid(id, "BUYER");
        return ApiResult.ok(map("status",o.status,"reason",o.cancelReason));
    }

    public record PaymentCommand(String requestKey) {}

    @PostMapping("/orders/{id}/attempts")
    public ApiResult pay(@PathVariable String id, @RequestBody(required=false) PaymentCommand input,
                         HttpServletResponse response) {
        return paymentResult(payment.submitPayment(id), response);
    }

    @PostMapping("/attempts/{id}/check")
    public ApiResult reconcile(@PathVariable String id, HttpServletResponse response) {
        return paymentResult(payment.checkAsUser(id), response);
    }

    @PostMapping("/callbacks/payments")
    public ApiResult paymentCallback(@RequestBody byte[] body,
                                    @RequestHeader(value="X-Service-Key",required=false) String key,
                                    @RequestHeader(value="X-Signature",required=false) String signature,
                                    HttpServletResponse response) {
        return paymentResult(payment.callback(body, key, signature), response);
    }

    private ApiResult paymentResult(PaymentAttempt p, HttpServletResponse response) {
        var data = map("orderId", p.orderId, "attemptId", p.attemptId, "amountFen", p.amountFen,
                "result", p.pending() ? "PENDING" : p.status.name(), "accepted", p.accepted,
                "status", mapper.order(p.orderId).status, "paidAt", p.paidAt, "gatewaySerial", p.gatewaySerial);
        if (!p.pending()) return ApiResult.ok(data);
        response.setStatus(202);
        return ApiResult.pending(data);
    }

    public record Proposal(String venue, String scheduledAt) {}
    public record Response(Integer version, String action) {
        int checkedVersion() {
            field(version != null && version > 0, "version", "请核对预约版本");
            return version;
        }
    }

    @PostMapping("/orders/{id}/meetings")
    public ApiResult propose(@PathVariable String id, @RequestBody Proposal input) {
        Instant when;
        try {
            when = OffsetDateTime.parse(text(input.scheduledAt(), "scheduledAt", 48))
                    .toInstant().truncatedTo(ChronoUnit.SECONDS);
        } catch (DateTimeException e) {
            throw new BizException("INVALID_FIELD","请输入含时区的有效时间","scheduledAt");
        }
        field(when.isBefore(Instant.parse("9999-12-31T23:59:59Z")), "scheduledAt", "面交时间超出范围");
        Meeting m = orders.proposeMeeting(new MeetCommand(id, input.venue(), when, 0, actor()));
        return ApiResult.ok(m);
    }

    @PostMapping("/meetings/{id}/confirm")
    public ApiResult confirmMeeting(@PathVariable String id, @RequestBody Response input) {
        Meeting m = orders.confirmMeeting(id, input.checkedVersion());
        return ApiResult.ok(map("confirmed", true, "meetingId", m.meetingId, "version", m.version));
    }

    @PostMapping("/meetings/{id}/actions")
    public ApiResult adjustMeeting(@PathVariable String id, @RequestBody Response input) {
        field("REJECT".equals(input.action()) || "WITHDRAW".equals(input.action()) || "CANCEL".equals(input.action()),
                "action","请选择拒绝、撤回或取消");
        Meeting m = orders.respondMeeting(new MeetingAction(id, input.checkedVersion(), input.action()));
        return ApiResult.ok(map("status", m.status, "version", m.version));
    }

    @PostMapping("/orders/{id}/delivery")
    public ApiResult deliver(@PathVariable String id) {
        var o = orders.registerDelivery(id);
        return ApiResult.ok(map("delivered", true, "deliveredAt", o.deliveredAt, "status", o.status));
    }

    @PostMapping("/orders/{id}/receipt")
    public ApiResult receive(@PathVariable String id) {
        var o = orders.confirmReceipt(id);
        return ApiResult.ok(map("status", o.status, "reviewEnabled", true, "completedAt", o.completedAt));
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public Order placeFromOffer(PlaceCommand cmd) {
        require(cmd.offerId != null && cmd.roundNo != null, "STALE_VERSION", "议价轮次无效");
        return orders.place(cmd);
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public Order lockOrder(String orderId) {
        Order o = mapper.lockOrder(orderId);
        require(o != null, "CONFLICT", "关联订单不存在");
        return o;
    }

    public Map<String,Object> caseSnapshot(String orderId) {
        return mapper.caseSnapshot(orderId);
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public Refund requestCancellation(String orderId, String caseId) {
        return payment.requestCancellation(orderId, caseId);
    }

    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    public Refund reconcileRefund(String refundId) {
        return payment.queryRefund(refundId);
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public void finishCancellation(String orderId, Refund refund) {
        payment.finishCancellation(orderId, refund);
    }

    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> aggregate(Map<String,Object> values) {
        return aggregate(new StatisticsQuery(values)).fields();
    }

    public TradeStatistics aggregate(StatisticsQuery query) {
        query.normalizeInterval(ZoneId.of("Asia/Shanghai"));
        require(query.validate(actor()), "FORBIDDEN", "无权统计该范围");
        var result = new TradeStatistics(mapper);
        result.aggregateCompleted(query);
        result.aggregateCancelled(query);
        return result;
    }
}
