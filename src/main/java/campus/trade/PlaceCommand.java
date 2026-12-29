package campus.trade;

import campus.market.Product;
import java.time.Instant;

/** 买家、议价来源、计价依据与规则均由服务器核定。直购端不接收成交价或交易身份。 */
public final class PlaceCommand {
    public final String productId, requestKey, buyerId, offerId;
    public final int priceVersion;
    public final Integer roundNo;

    Product product;
    Instant createdAt;
    int payMinutes;
    String ruleVersionId;

    public PlaceCommand(String productId, int priceVersion, String requestKey,
                        String buyerId, String offerId, Integer roundNo) {
        this.productId = productId;
        this.priceVersion = priceVersion;
        this.requestKey = requestKey;
        this.buyerId = buyerId;
        this.offerId = offerId;
        this.roundNo = roundNo;
    }

    public record DirectPurchase(String productId, Integer priceVersion, String requestKey) {}
}
