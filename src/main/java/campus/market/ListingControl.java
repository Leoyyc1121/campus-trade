package campus.market;

import campus.account.AccountController;
import campus.common.*;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import static campus.common.Support.*;

@Service
class ListingControl {
    private final MarketMapper mapper;
    private final ImageStore images;
    private final AccountController account;
    private final BargainControl bargain;
    private final Audit audit;

    ListingControl(MarketMapper mapper, ImageStore images, BargainControl bargain, Audit audit,
                   @Lazy AccountController account) {
        this.mapper = mapper;
        this.images = images;
        this.bargain = bargain;
        this.audit = audit;
        this.account = account;
    }

    private void checkCategory(String id) {
        Category category = mapper.category(id);
        Category parent = category == null || category.parentId() == null ? null : mapper.category(category.parentId());
        field(parent != null && parent.level() == 1 && category.allowsListing(parent.categoryId()),
                "categoryId", "请选择有效的二级分类");
    }

    @Transactional
    public Product publishListing(ListingDraft draft) {
        String actorId = actor();
        draft.validate(true);
        checkCategory(draft.categoryId());
        Product p = new Product();
        p.productId = id("P");
        p.sellerId = actorId;
        List<ProductImage> rows = images.claim(p.productId, actorId, draft.imageIds());
        p.publish(draft);
        save(p);
        mapper.saveImages(rows);
        return p;
    }

    @Transactional
    public Product editListing(String id, ListingDraft draft) {
        String actorId = actor();
        Product p = mapper.lockProduct(id);
        require(p.sellerId.equals(actorId), "FORBIDDEN", "只能修改本人商品");
        draft.validate(false);
        if (draft.categoryId() != null) checkCategory(draft.categoryId());
        p.edit(draft);
        List<ProductImage> rows = draft.imageIds() == null ? null : images.claim(id, actorId, draft.imageIds());
        save(p);
        if (rows != null) mapper.saveImages(rows);
        if (p.priceVersion != p.priorVersion) bargain.invalidateAll(id, null, "改价");
        return p;
    }

    @Transactional
    public Product changeVisibility(VisibilityCommand cmd) {
        String actorId = actor();
        Product p = mapper.lockProduct(cmd.productId());
        ListingDraft.text(cmd.action(), "action", 24);
        boolean governance = "RESTRICT".equals(cmd.action()) || "UNRESTRICT".equals(cmd.action());
        p.governanceAction = governance;
        if (governance) {
            require(admin() && !actorId.equals(p.sellerId), "FORBIDDEN", "无权执行此治理操作");
            ListingDraft.text(cmd.reason(), "reason", 65_535);
            mapper.moderate(cmd, actorId);
            audit.log("PRODUCT", p.productId, cmd.action(), cmd.caseId() == null ? requestId() : cmd.caseId());
        } else {
            field("HIDE".equals(cmd.action()) || "RESTORE".equals(cmd.action()), "action", "请选择有效操作");
            require(actorId.equals(p.sellerId), "FORBIDDEN", "只能管理本人商品");
        }
        if ("HIDE".equals(cmd.action()) || "RESTRICT".equals(cmd.action())) {
            p.hide(cmd.reason());
            bargain.invalidateAll(p.productId, null, "下架");
        } else {
            p.restoreVisibility(actorId);
        }
        save(p);
        if (governance) account.emit(new TradeEvent(id("N"), p.sellerId, "PRODUCT", p.productId));
        return p;
    }

    void save(Product p) {
        require(mapper.saveProduct(p) == 1, "CONFLICT", "商品状态已变，请刷新重试");
    }
}
