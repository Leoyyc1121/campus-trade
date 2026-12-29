package campus.governance;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CreditLedgerTest {
    @Test void displayClampsButRawIsPreserved(){
        var l=new CreditLedger("x",103);
        assertEquals(100,l.displayScore());
        assertEquals(103,l.rawScore());
        assertEquals(0,new CreditLedger("x",-1).displayScore());
    }
    @Test void reversalUsesHistoricalValue(){
        var original=CreditEvent.post("x","REVIEW","v",2,null);
        var rev=CreditLedger.reverse(original);
        assertEquals(-2,rev.delta());assertEquals(original.eventId(),rev.reversalOf());
        assertEquals(100,new CreditLedger("x",103+rev.delta()).displayScore());
    }
    @Test void everyRatingHasAnEvent(){
        int[] expected={-2,-2,0,2,2};
        var rules=new Rules(2,-2,-5,24,7,3,3);
        for(int i=0;i<5;i++){
            var review=new Review("V","O","buyer","seller",i+1,"");
            var event=CreditLedger.applyReview(review,rules);
            assertEquals("seller",event.userId());assertEquals(expected[i],event.delta());
        }
    }
}
