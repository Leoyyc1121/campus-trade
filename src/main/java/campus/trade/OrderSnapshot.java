package campus.trade;

import campus.market.Product;
import java.util.List;
import static campus.common.Support.require;

/** 快照只在建单事务插入。图片引用按原顺序保存，不能跟随在售页更新。 */
final class OrderSnapshot {
    String orderId, productId, title, sellerId, conditionDescription, categoryAtOrder;
    int priceVersion;
    long listedFen, agreedFen;
    List<String> imageRefs;

    OrderSnapshot capture(Product p, long agreed) {
        productId = p.productId;
        title = p.title;
        sellerId = p.sellerId;
        conditionDescription = p.conditionDescription;
        categoryAtOrder = p.categoryId;
        priceVersion = p.priceVersion;
        listedFen = p.priceFen;
        agreedFen = agreed;
        require(p.imageRefs != null && !p.imageRefs.isEmpty() && p.imageRefs.size() <= 6,
                "CONFLICT", "实物图不完整，不能建立订单");
        imageRefs = List.copyOf(p.imageRefs);
        return this;
    }
}
