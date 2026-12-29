package campus.market;

import java.time.Instant;

record OfferRound(int roundNo, String proposerId, long amountFen, Instant proposedAt, String offerId) {
    boolean validateAmount(long listedFen) {
        return amountFen > 0 && amountFen <= listedFen;
    }
}
