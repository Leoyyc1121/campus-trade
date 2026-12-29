package campus.account;
import campus.common.TradeEvent;
import java.time.Instant;
import static campus.common.Support.*;

record Notification(String eventId,String recipientId,String eventType,String targetId,
                    String status,Instant createdAt,Instant statusAt,Instant nextRetryAt,Instant readAt) {
    static Notification emit(TradeEvent e){
        return new Notification(e.eventId(),e.recipientId(),e.eventType(),e.ref(),"PENDING",e.occurredAt(),null,now(),null);
    }
    boolean retry(Instant time){return "PENDING".equals(status)&&!time.isBefore(nextRetryAt);}
    Instant markRead(String user){
        require(recipientId.equals(user),"FORBIDDEN","提醒仅对本人开放");
        return readAt==null?now():readAt;
    }
}
