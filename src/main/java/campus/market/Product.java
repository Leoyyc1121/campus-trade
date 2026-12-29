package campus.market;

import java.time.Instant;
import campus.common.BizException;
import java.util.List;
import static campus.common.Support.*;

enum SaleStatus { AVAILABLE, RESERVED, SOLD, REPOST_REQUIRED }
enum Visibility { PUBLIC, HIDDEN, RESTRICTED }

/** 一条记录对应一件实物。交易进度和展示限制独立演进。 */
public class Product {
    public String productId, sellerId, categoryId, title, conditionDescription, campus, deliveryArea;
    public long priceFen;
    public int priceVersion;
    public List<String> imageRefs;
    // 供建单使用，绝不回写商品的挂牌金额。
    public long agreedFen;

    Instant publishedAt;
    SaleStatus saleStatus, priorStatus;
    Visibility visibility;
    int priorVersion;
    boolean sellerHidden, governanceAction;
    String occupyingOrder, parentCategoryId;

    void publish(ListingDraft draft) {
        apply(draft);
        priceVersion = 1;
        saleStatus = SaleStatus.AVAILABLE;
        visibility = Visibility.PUBLIC;
        publishedAt = now();
    }

    private void apply(ListingDraft d) {
        if (d.title() != null) title = d.title().strip();
        if (d.categoryId() != null) categoryId = d.categoryId();
        if (d.conditionDescription() != null) conditionDescription = d.conditionDescription().strip();
        if (d.campus() != null) campus = d.campus();
        if (d.deliveryArea() != null) deliveryArea = d.deliveryArea().strip();
        if (d.priceFen() != null) priceFen = d.priceFen();
    }

    void edit(ListingDraft draft) {
        checkVersion(draft.priceVersion());
        require(visibility != Visibility.RESTRICTED, "CONFLICT", "须先解除治理限制");
        if (Boolean.TRUE.equals(draft.repost())) {
            require(saleStatus == SaleStatus.REPOST_REQUIRED, "CONFLICT", "该商品不处于待重发状态");
            saleStatus = SaleStatus.AVAILABLE;
            publishedAt = now();
        }
        require(saleStatus == SaleStatus.AVAILABLE, "CONFLICT", "当前状态不允许编辑，请先核对交易进度");
        if (draft.priceFen() != null && draft.priceFen() != priceFen) priceVersion++;
        apply(draft);
    }

    void hide(String reason) {
        if (governanceAction) {
            ListingDraft.text(reason, "reason", 65_535);
            visibility = Visibility.RESTRICTED;
        } else {
            sellerHidden = true;
            if (visibility != Visibility.RESTRICTED) visibility = Visibility.HIDDEN;
        }
    }

    void restoreVisibility(String actor) {
        if (governanceAction) {
            visibility = sellerHidden ? Visibility.HIDDEN : Visibility.PUBLIC;
        } else {
            require(sellerId.equals(actor), "FORBIDDEN", "不能恢复他人商品");
            require(visibility != Visibility.RESTRICTED, "CONFLICT", "须先解除治理限制");
            require(saleStatus == SaleStatus.AVAILABLE, "CONFLICT", "当前状态不允许恢复展示");
            sellerHidden = false;
            visibility = Visibility.PUBLIC;
        }
    }

    boolean available() { return saleStatus == SaleStatus.AVAILABLE && visibility == Visibility.PUBLIC; }

    void checkVersion(int version) {
        if(version != priceVersion) throw new BizException("STALE_VERSION", "标价已更新，当前为 " + priceFen + " 分，请重新核对", "priceVersion");
    }

    void checkAvailable() {
        require(saleStatus != SaleStatus.RESERVED, "RESERVED", "商品已被预订");
        require(available(), "CONFLICT", "商品已售或已下架");
    }

    boolean reserve(int version) {
        if (!available() || version != priceVersion) return false;
        saleStatus = SaleStatus.RESERVED;
        return true;
    }

    void verifyOccupancy(String orderId) {
        require(saleStatus == SaleStatus.RESERVED && orderId.equals(occupyingOrder),
                "CONFLICT", "商品已不属于本订单，请核对占用记录");
    }

    void release(String orderId) {
        verifyOccupancy(orderId);
        saleStatus = SaleStatus.AVAILABLE;
    }

    void markSold(String orderId) {
        verifyOccupancy(orderId);
        saleStatus = SaleStatus.SOLD;
    }

    void requireRepost() { saleStatus = SaleStatus.REPOST_REQUIRED; }
}
