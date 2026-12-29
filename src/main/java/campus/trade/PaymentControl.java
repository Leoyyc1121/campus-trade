package campus.trade;

import campus.common.*;
import campus.market.MarketController;
import org.slf4j.*;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;

import java.util.*;
import java.util.concurrent.*;
import jakarta.annotation.PreDestroy;

import static campus.common.Support.*;
import static campus.trade.OrderControl.one;

/** 保证资金操作先登记、再出站。所有同步答复、推送与查单共用同一状态迁移。 */
@Service
public class PaymentControl {
    private static final Logger logger = LoggerFactory.getLogger(PaymentControl.class);
    private final TradeMapper mapper;
    private final OrderControl orders;
    private final MockPaymentGateway gateway;
    private final MarketController market;
    private final TransactionTemplate separate;
    private final ExecutorService workers = Executors.newFixedThreadPool(6);
    private final Set<String> inFlight = ConcurrentHashMap.newKeySet();

    public PaymentControl(TradeMapper mapper, OrderControl orders, MockPaymentGateway gateway,
                          @Lazy MarketController market, PlatformTransactionManager manager) {
        this.mapper = mapper;
        this.orders = orders;
        this.gateway = gateway;
        this.market = market;
        this.separate = new TransactionTemplate(manager);
        this.separate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    private record Submission(PaymentAttempt attempt, boolean created) {}

    PaymentAttempt submitPayment(String id) {
        Submission submission = separate.execute(t -> {
            Order o = orders.lock(id);
            require(o.buyerId.equals(actor()), "FORBIDDEN", "仅买家可发起付款");
            PaymentAttempt prior = mapper.byRequest(id, requestId());
            if (prior != null) return new Submission(prior, false);
            PaymentAttempt pending = mapper.pending(id);
            if (pending != null) return new Submission(pending, false);
            PaymentAttempt p = new PaymentAttempt().start(o);
            require(mapper.snapshot(id).agreedFen == p.amountFen, "AMOUNT_MISMATCH", "请核对快照金额");
            one(mapper.insertAttempt(p));
            mapper.appendAudit("PAYMENT", p.attemptId, "STARTED", o.orderId);
            return new Submission(p, true);
        });
        PaymentAttempt p = submission.attempt();
        if (!submission.created()) return p;
        return settle(p, gateway.pay(p));
    }

    /** 发起取消时先在数据库锁外查询原尝试，进入取消事务后还会重新检查。 */
    PaymentAttempt beforeCancel(String orderId) {
        Order o = mapper.order(orderId);
        require(o != null && o.buyerId.equals(actor()), "FORBIDDEN", "仅买家可取消订单");
        var pending = mapper.pending(orderId);
        return pending == null ? null : reconcile(pending.attemptId);
    }

    PaymentAttempt checkAsUser(String attemptId) {
        String id = mapper.paymentOrder(attemptId);
        Order o = id == null ? null : mapper.order(id);
        require(o != null && (o.participant(actor()) || admin()), "FORBIDDEN", "无权核对此笔付款");
        return reconcile(attemptId);
    }

    PaymentAttempt reconcile(String attemptId) {
        PaymentAttempt p = mapper.attempt(attemptId);
        require(p != null, "CONFLICT", "找不到原尝试");
        if (!p.pending()) return p;
        return settle(p, gateway.queryPayment(attemptId));
    }

    private PaymentAttempt settle(PaymentAttempt p, PayReply reply) {
        if (reply == null || "ABSENT".equals(reply.result())) {
            // 仅原号查单得到“已封存且无记录”时可视作失败；超时继续保留占用。
            reply = new PayReply(p.orderId, p.attemptId, p.amountFen,
                    reply == null ? "PENDING" : "FAILED", null, null, now());
        }
        if (!p.attemptId.equals(reply.attemptId()) || !p.orderId.equals(reply.orderId())) {
            mapper.appendAudit("PAYMENT", p.attemptId, "INVALID_REFERENCE", p.orderId);
            throw new BizException("CONFLICT", "付款回执编号不符，待核对");
        }
        return applyReply(reply);
    }

    PaymentAttempt callback(byte[] body, String key, String signature) {
        PayReply verified = gateway.verifyCallback(body, key, signature);
        campus.common.Audit.markVerifiedPaymentService();
        return applyReply(verified);
    }

    private record Settlement(PaymentAttempt attempt, String refundId, String error) {}

    PaymentAttempt applyReply(PayReply reply) {
        String orderId = mapper.paymentOrder(reply.attemptId());
        require(orderId != null && orderId.equals(reply.orderId()), "CONFLICT", "付款回执编号不符");
        Settlement result = separate.execute(t -> {
            Order o = orders.lock(orderId);
            PaymentAttempt p = mapper.lockAttempt(reply.attemptId());
            if (!p.verifyResult(reply) || o.agreedFen != p.amountFen) {
                String code = !Objects.equals(reply.amountFen(), p.amountFen) || o.agreedFen != p.amountFen
                        ? "AMOUNT_MISMATCH" : "CONFLICT";
                mapper.appendAudit("PAYMENT", p.attemptId, code, p.orderId);
                return new Settlement(p, null, code);
            }
            if (p.status == PaymentAttemptState.SUCCESS) {
                if ("SUCCESS".equals(reply.result()) && (!Objects.equals(p.gatewaySerial,reply.serial())
                        || !Objects.equals(p.paidAt,reply.paidAt()))) {
                    mapper.appendAudit("PAYMENT", p.attemptId, "INCONSISTENT_RECEIPT", p.orderId);
                    return new Settlement(p, null, "CONFLICT");
                }
                return new Settlement(p, null, null);
            }
            if ("PENDING".equals(reply.result())) {
                p.markPending();
            } else if ("FAILED".equals(reply.result())) {
                p.recordFailure();
            } else {
                p.recordSuccess(reply);
                if (o.status == OrderState.PENDING_PAYMENT && p.paidAt.isBefore(o.payDeadline)
                        && mapper.accepted(o.orderId) == null && p.expectedStatus != PaymentAttemptState.FAILED) {
                    o.recordPayment(p);
                    orders.save(o, "PENDING_DELIVERY", p.attemptId);
                    orders.notice(o, "ORDER", o.buyerId, o.sellerId);
                }
            }
            if (p.expectedStatus != p.status) {
                one(mapper.saveAttempt(p));
                mapper.appendAudit("PAYMENT", p.attemptId, p.status.name(), p.orderId);
            }
            String refundId = p.status == PaymentAttemptState.SUCCESS && !p.accepted
                    ? refundLate(p, o).refundId : null;
            if (o.status == OrderState.PENDING_PAYMENT && !o.payDeadline.isAfter(now())
                    && mapper.pending(orderId) == null && mapper.accepted(orderId) == null) {
                o.cancelUnpaid("TIMEOUT");
                orders.releaseCancelled(o, p.attemptId);
            }
            return new Settlement(p, refundId, null);
        });
        if (result.error() != null) throw new BizException(result.error(),
                result.error().equals("AMOUNT_MISMATCH") ? "金额异常，待人工核对" : "付款流水异常，待核对");
        if (result.refundId() != null) sendRefund(result.refundId());
        return result.attempt();
    }

    private Refund refundLate(PaymentAttempt p, Order o) {
        String reason = o.status == OrderState.CANCELLED ? "AFTER_CANCEL"
                : o.status == OrderState.PENDING_PAYMENT && !p.paidAt.isBefore(o.payDeadline) ? "LATE" : "EXTRA";
        return register(p, reason, null);
    }

    private Refund register(PaymentAttempt p, String reason, String resolution) {
        Refund refund = mapper.bySerial(p.gatewaySerial);
        if (refund != null) {
            require(Objects.equals(refund.resolutionId, resolution), "CONFLICT", "退款来源不符");
            return refund;
        }
        refund = Refund.request(p);
        refund.reason = reason;
        refund.resolutionId = resolution;
        one(mapper.insertRefund(refund));
        mapper.appendAudit("REFUND", refund.refundId, reason, p.gatewaySerial);
        return refund;
    }

    /** 调用方已持有案件锁。裁决、履约状态和原流水退款号同一事务落库。 */
    Refund requestCancellation(String orderId, String caseId) {
        Order o = orders.lock(orderId);
        String resolution = mapper.cancellationDecision(orderId, caseId);
        require(resolution != null, "CONFLICT", "请核实案件与取消决定");
        PaymentAttempt p = mapper.accepted(orderId);
        require(p != null && p.amountFen == o.agreedFen, "CONFLICT", "未核实本单有效付款");
        Refund prior = mapper.bySerial(p.gatewaySerial);
        if (prior != null) {
            require(resolution.equals(prior.resolutionId), "CONFLICT", "原款已关联其他退款");
            return prior;
        }
        o.requestCancellation(caseId);
        orders.save(o, "CANCELLING", caseId);
        orders.notice(o, "ORDER", o.buyerId, o.sellerId);
        Refund refund = register(p, "DECISION", resolution);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                dispatch(refund.refundId, () -> sendRefund(refund.refundId));
            }
        });
        return refund;
    }

    /** 在订单、案件、退款、信用和商品变更的共同事务内调用。 */
    void finishCancellation(String orderId, Refund input) {
        Order o = orders.lock(orderId);
        Refund refund = mapper.lockRefund(input.refundId);
        PaymentAttempt p = mapper.accepted(orderId);
        require(refund != null && p != null && p.gatewaySerial.equals(refund.originalSerial)
                        && input.resolutionId != null && input.resolutionId.equals(refund.resolutionId),
                "CONFLICT", "裁决与原流水不一致");
        if (o.status == OrderState.CANCELLED && o.cancelReason == CancelReason.DECISION) return;
        o.finishCancellation(refund);
        orders.cancelConfirmedMeeting(o);
        market.requireRepost(o.productId, orderId);
        orders.save(o, "CANCELLED_DECISION", refund.refundId);
        orders.notice(o, "ORDER", o.buyerId, o.sellerId);
    }

    Refund sendRefund(String refundId) {
        // 标为待核对再出站，即使发出后进程退出，恢复任务也只会查原号。
        Refund sending = separate.execute(t -> {
            Refund r = mapper.lockRefund(refundId);
            require(r != null, "CONFLICT", "退款记录不存在");
            if (r.status == RefundState.SUCCESS || r.status == RefundState.PENDING) return null;
            if (r.status == RefundState.FAILED) r.retry();
            else r.markPending();
            one(mapper.saveRefund(r));
            mapper.appendAudit("REFUND", refundId, "REQUESTED", r.originalSerial);
            return r;
        });
        return sending == null ? mapper.refund(refundId) : recordRefund(refundId, gateway.refund(sending));
    }

    Refund queryRefund(String refundId) {
        Refund existing = mapper.refund(refundId);
        require(existing != null, "CONFLICT", "退款记录不存在");
        if (existing.status == RefundState.SUCCESS) return existing;
        if (existing.status == RefundState.CREATED || existing.status == RefundState.FAILED) {
            return sendRefund(refundId);
        }
        Refund verified = recordRefund(refundId, gateway.queryRefund(refundId));
        return verified.status == RefundState.FAILED ? sendRefund(refundId) : verified;
    }

    private Refund recordRefund(String id, RefundReply reply) {
        return separate.execute(t -> {
            Refund r = mapper.lockRefund(id);
            if (r.status == RefundState.SUCCESS || reply == null) return r;
            if ("ABSENT".equals(reply.result()) && id.equals(reply.refundId())) {
                r.markFailed("ABSENT");
            } else if (!r.matches(reply)) {
                mapper.appendAudit("REFUND", id, "INVALID_RECEIPT", r.originalSerial);
                return r;
            } else if ("SUCCESS".equals(reply.result())) {
                r.confirm(reply);
            } else if ("FAILED".equals(reply.result())) {
                r.markFailed("GATEWAY_FAILED");
            } else r.markPending();
            if (r.expectedStatus != r.status) {
                one(mapper.saveRefund(r));
                mapper.appendAudit("REFUND", id, r.failureReason == null ? r.status.name() : r.failureReason,
                        r.originalSerial);
            }
            return r;
        });
    }

    @Scheduled(initialDelay=3000, fixedDelay=15000)
    void recover() {
        for (String id : mapper.due("orders")) dispatch(id, () -> orders.cancelUnpaid(id, "TIMEOUT"));
        for (String id : mapper.due("payments")) dispatch(id, () -> reconcile(id));
        // 取消裁决由 DisputeControl 负责恢复，才能在退款成功后联动解锁与结案。
        for (String id : mapper.due("refunds")) dispatch(id, () -> queryRefund(id));
    }

    private void dispatch(String id, Runnable task) {
        if (!inFlight.add(id)) return;
        workers.execute(() -> {
            try {
                task.run();
            } catch (Exception e) {
                logger.warn("交易 {} 暂未完成恢复，下一周期复查 ({})", id, e.getClass().getSimpleName());
            } finally {
                inFlight.remove(id);
            }
        });
    }

    @PreDestroy void stop() { workers.shutdownNow(); }
}
