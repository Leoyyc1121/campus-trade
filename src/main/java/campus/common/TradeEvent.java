package campus.common;
import java.time.Instant;

public record TradeEvent(String eventId,String recipientId,String eventType,String ref,Instant occurredAt) {
    public TradeEvent(String eventId,String recipientId,String eventType,String ref){
        this(eventId,recipientId,eventType,ref,Support.now());
    }
}
