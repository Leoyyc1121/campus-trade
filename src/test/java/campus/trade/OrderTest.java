package campus.trade;

import campus.common.BizException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static campus.trade.OrderState.*;
import java.time.Instant;

class OrderTest {
    private Order order(){
        Order o=new Order();
        o.orderId="O1";o.buyerId="buyer";o.sellerId="seller";
        o.status=PENDING_PAYMENT;o.agreedFen=4800;o.payDeadline=Instant.parse("2026-12-17T04:15:00Z");
        return o;
    }
    private PaymentAttempt success(Order o,long offset){
        PaymentAttempt p=new PaymentAttempt();
        p.orderId=o.orderId;p.amountFen=o.agreedFen;p.status=PaymentAttemptState.SUCCESS;
        p.paidAt=o.payDeadline.plusSeconds(offset);
        return p;
    }
    @Test void deadlineIsExclusive(){
        Order o=order();
        assertThrows(BizException.class,()->o.recordPayment(success(o,0)));
        assertEquals(PENDING_PAYMENT,o.status);
        PaymentAttempt valid=success(o,-1);o.recordPayment(valid);
        assertTrue(valid.accepted);
        assertThrows(BizException.class,()->o.recordPayment(success(o,-1)));
    }
    @Test void amountAndReferenceMustMatch(){
        Order o=order();PaymentAttempt p=success(o,-1);p.amountFen=6000;
        assertThrows(BizException.class,()->o.recordPayment(p));
        p.amountFen=4800;p.orderId="O2";
        assertThrows(BizException.class,()->o.recordPayment(p));
        assertFalse(p.accepted);
    }
    @Test void receiptRequiresDeliveryAndNoDispute(){
        var o=order();o.recordPayment(success(o,-1));
        assertTrue(o.acceptsMeeting());
        assertThrows(BizException.class,()->o.complete("buyer"));
        o.deliveredAt=Instant.now();assertFalse(o.acceptsMeeting());
        assertThrows(BizException.class,()->o.complete("other"));
        o.locked=true;assertThrows(BizException.class,()->o.complete("buyer"));
        o.locked=false;o.complete("buyer");var first=o.completedAt;
        o.complete("buyer");assertEquals(first,o.completedAt);
    }
}
