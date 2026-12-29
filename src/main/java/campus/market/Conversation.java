package campus.market;

import java.util.HashSet;
import java.util.Set;
import static campus.common.Support.*;

class Conversation {
    String conversationId, productId, buyerId, sellerId;
    final Set<String> foldedBy = new HashSet<>();
    private MarketMapper mapper;

    public void setBuyerFolded(boolean folded) { if (folded) foldedBy.add(buyerId); }
    public void setSellerFolded(boolean folded) { if (folded) foldedBy.add(sellerId); }
    public boolean isBuyerFolded() { return foldedBy.contains(buyerId); }
    public boolean isSellerFolded() { return foldedBy.contains(sellerId); }

    boolean checkParticipant(String actor) {
        return buyerId.equals(actor) || sellerId.equals(actor);
    }

    String other(String actor) { return buyerId.equals(actor) ? sellerId : buyerId; }

    void fold(String actor) { foldedBy.add(actor); }

    void bind(MarketMapper mapper) { this.mapper = mapper; }

    /** 提交者先锁会话，再调用本方法核对重发。返回原对象引用表示本次新建。 */
    Message appendMessage(Message msg) {
        require(checkParticipant(msg.senderId), "FORBIDDEN", "不可访问他人会话");
        Message original = mapper.originalMessage(msg);
        if (original != null) {
            require(original.body.equals(msg.body), "REPLAY_CONFLICT", "相同消息号不能更换正文");
            return original;
        }
        msg.record(msg.body);
        require(mapper.saveMessage(msg) == 1, "CONFLICT", "消息未保存");
        return msg;
    }
}
