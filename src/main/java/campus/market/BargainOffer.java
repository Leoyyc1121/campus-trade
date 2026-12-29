package campus.market;

import static campus.common.Support.*;

enum BargainOfferState { OPEN, ACCEPTED, REJECTED, INVALIDATED }

/** 商品行锁串行化同一件实物的改价、议价与建单。轮次永远追加，不能改写。 */
class BargainOffer {
    String offerId, productId, buyerId, sellerId;
    int activeRoundNo, priceVersion;
    BargainOfferState status;
    OfferRound current;
    int priorRound;

    void open(OfferRound first) {
        activeRoundNo = 1;
        current = first;
        status = BargainOfferState.OPEN;
    }

    void counter(OfferRound next) {
        require(status == BargainOfferState.OPEN && next.roundNo() == activeRoundNo + 1,
                "CONFLICT", "当前议价已更新");
        checkRecipient(next.proposerId());
        current = next;
        activeRoundNo = next.roundNo();
    }

    boolean checkActive(int round, int version) {
        return status == BargainOfferState.OPEN && activeRoundNo == round && version == priceVersion;
    }

    void checkRecipient(String actor) {
        require(buyerId.equals(actor) || sellerId.equals(actor), "FORBIDDEN", "无权操作此议价");
        require(!actor.equals(current.proposerId()), "FORBIDDEN", "只能答复对方的报价");
    }

    void accept(int round) {
        require(checkActive(round, priceVersion), "CONFLICT", "该报价已失效");
        status = BargainOfferState.ACCEPTED;
    }

    void reject(String actor) {
        checkRecipient(actor);
        status = BargainOfferState.REJECTED;
    }

    void invalidate(String reason) {
        require(!reason.isBlank() && status == BargainOfferState.OPEN, "CONFLICT", "只有进行中的议价可失效");
        status = BargainOfferState.INVALIDATED;
    }
}
