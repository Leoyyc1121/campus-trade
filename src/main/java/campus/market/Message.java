package campus.market;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;
import static campus.common.Support.*;

class Message {
    // 同一秒内也按入库次序排序。会话锁串行化写入，编号尾部随机段区分应用重启。
    private static final AtomicLong LAST = new AtomicLong();
    public String conversationId, senderId, clientMessageId, messageId, body;
    public Instant sentAt;

    void record(String text) {
        ListingDraft.text(text, "body", 65_535);
        body = text;
        sentAt = now();
        long tick = LAST.updateAndGet(last -> Math.max(last + 1, System.currentTimeMillis()));
        messageId = "M" + tick + token(12);
    }
}
