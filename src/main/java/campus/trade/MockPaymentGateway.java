package campus.trade;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;

import static campus.common.Support.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** IF-02、IF-03。服务身份通过受信 HTTPS 信道传输，回调另验原始请求字节的签名。 */
@Component
public final class MockPaymentGateway {
    private final String gatewayId;
    private final String serviceKey;
    private final ObjectMapper codec;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    public MockPaymentGateway(@Value("${campus.payment-url}") String url,
                              @Value("${campus.service-key}") String serviceKey,
                              ObjectMapper codec) {
        if (!url.startsWith("https://") || serviceKey.isBlank()) throw new IllegalArgumentException("模拟支付配置无效");
        this.gatewayId = url + "/mock/v1/";
        this.serviceKey = serviceKey;
        this.codec = codec;
    }

    PayReply pay(PaymentAttempt attempt) {
        return call("payments", map("orderId", attempt.orderId, "attemptId", attempt.attemptId,
                "amountFen", attempt.amountFen), PayReply.class, null);
    }

    PayReply queryPayment(String attemptId) {
        var absent = new PayReply(null, attemptId, null, "ABSENT", null, null, null);
        return call("payments/" + attemptId, null, PayReply.class, absent);
    }

    RefundReply refund(Refund refund) {
        return call("refunds", map("orderId", refund.orderId, "originalSerial", refund.originalSerial,
                "refundId", refund.refundId, "amountFen", refund.amountFen), RefundReply.class, null);
    }

    RefundReply queryRefund(String refundId) {
        var absent = new RefundReply(null, null, refundId, null, "ABSENT", null, null);
        return call("refunds/" + refundId, null, RefundReply.class, absent);
    }

    private <T> T call(String path, Object data, Class<T> type, T absent) {
        var builder = HttpRequest.newBuilder(URI.create(gatewayId + path))
                .header("X-Service-Key", serviceKey).timeout(Duration.ofSeconds(4));
        if (data != null) builder.header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json(data)));
        try {
            var response = client.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
            return decode(response.statusCode(), response.body(), type, absent);
        } catch (IOException e) {
            return null; // 超时与不完整应答均不是“确认无款”
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    // 路由错误、网关离线和普通 404 都不能作为无款凭据。仅接受原号查单的明确答复。
    <T> T decode(int status, byte[] body, Class<T> type, T absent) throws IOException {
        if (status != 200 && status != 404) return null;
        var payload = codec.readTree(body);
        if (payload == null || !payload.isObject()) return null;
        if (status == 404) {
            if (absent == null || !"ABSENT".equals(payload.path("result").textValue())) return null;
            String field = type == PayReply.class ? "attemptId" : "refundId";
            return payload.path(field).isTextual() && absent.equals(codec.treeToValue(payload, type))
                    ? absent : null;
        }
        if ("ABSENT".equals(payload.path("result").textValue())) return null;
        return codec.treeToValue(payload, type);
    }

    PayReply verifyCallback(byte[] body, String key, String signature) {
        require(key != null && MessageDigest.isEqual(key.getBytes(UTF_8), serviceKey.getBytes(UTF_8))
                        && signature != null && signature.matches("[0-9a-fA-F]{64}"),
                "FORBIDDEN", "回执来源无效");
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(serviceKey.getBytes(UTF_8), "HmacSHA256"));
            require(MessageDigest.isEqual(mac.doFinal(body), HexFormat.of().parseHex(signature)),
                    "FORBIDDEN", "回执校验失败");
            PayReply payload = codec.readValue(body, PayReply.class);
            require(payload != null && payload.attemptId() != null && payload.orderId() != null,
                    "FORBIDDEN", "缺少回执编号");
            return payload;
        } catch (GeneralSecurityException | IOException ex) {
            throw new campus.common.BizException("FORBIDDEN", "回执校验失败");
        }
    }
}
