package campus.account;

import static org.junit.jupiter.api.Assertions.*;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class SessionTest {
    @Test void exactExpirationAndLogout(){
        var now=Instant.parse("2026-12-17T04:15:00Z");
        var s=new LoginSession("S","U",new byte[32],now,"ACTIVE");
        assertTrue(s.validate(now.minusSeconds(1)));
        assertFalse(s.validate(now));
        assertEquals("EXPIRED",s.expire(now).status());
        assertEquals("REVOKED",s.revoke().expire(now).status());
        assertFalse(s.revoke().validate(now.minusSeconds(1)));
    }
}
