package campus.trade;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class MockPaymentGatewayTest {
    private final MockPaymentGateway gateway = new MockPaymentGateway(
            "https://localhost", UUID.randomUUID().toString(), new ObjectMapper().findAndRegisterModules());
    private final PayReply expected = new PayReply(null,"A1",null,"ABSENT",null,null,null);
    private final RefundReply refund = new RefundReply(null,null,"F1",null,"ABSENT",null,null);

    @Test void onlyExplicitAbsenceForTheQueriedPaymentIsConclusive() throws IOException {
        byte[] body = """
                {"result":"ABSENT","attemptId":"A1"}
                """.getBytes(UTF_8);
        assertSame(expected, gateway.decode(404, body, PayReply.class, expected));
        assertNull(gateway.decode(404, body, PayReply.class, null));
        assertNull(gateway.decode(503, body, PayReply.class, expected));
        assertNull(gateway.decode(200, body, PayReply.class, expected));
        for (String json : new String[]{"{}", "null", """
                {"result":"ABSENT","attemptId":"a1"}
                """, """
                {"result":"ABSENT"}
                """, """
                {"result":"FAILED","attemptId":"A1"}
                """}) {
            assertNull(gateway.decode(404, json.getBytes(UTF_8), PayReply.class, expected));
        }
    }

    @Test void refundAbsenceAlsoRequiresTheOriginalId() throws IOException {
        byte[] body = """
                {"result":"ABSENT","refundId":"F1"}
                """.getBytes(UTF_8);
        assertSame(refund, gateway.decode(404, body, RefundReply.class, refund));
        assertNull(gateway.decode(404, "{}".getBytes(UTF_8), RefundReply.class, refund));
        assertNull(gateway.decode(404, """
                {"result":"ABSENT","refundId":"F2"}
                """.getBytes(UTF_8), RefundReply.class, refund));
    }
}
