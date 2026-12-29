package campus.market;

import campus.account.AccountController;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import java.util.*;
import static campus.common.Support.*;

@Service
class CatalogControl {
    private final MarketMapper mapper;
    private final AccountController accounts;

    CatalogControl(MarketMapper mapper, @Lazy AccountController accounts) {
        this.mapper = mapper;
        this.accounts = accounts;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String,Object> findVisible(SearchCriteria q) {
        field(q.validate(), q.invalidField(), "请检查筛选条件和价格范围");
        if (q.categoryId() != null) field(mapper.category(q.categoryId()) != null, "categoryId", "分类不存在");
        return cards(mapper.search(q));
    }

    @Transactional
    public boolean changeFavorite(String id, boolean keep) {
        String viewerId = actor();
        Product p = mapper.lockProduct(id);
        Favorite f = mapper.favorite(viewerId, id);
        if (keep && f == null) {
            p.checkAvailable();
            mapper.insertFavorite(Favorite.add(viewerId, id));
        } else if (!keep && f != null) {
            f.remove(viewerId);
            mapper.deleteFavorite(viewerId, id);
        }
        return keep;
    }

    private void enrich(Map<String,Object> row, Map<String,Object> profile) {
        row.put("seller", profile.get("nickname"));
        row.put("sellerCampus", profile.get("campus"));
        for (String key : List.of("score", "count", "mean", "smallSample")) row.put(key, profile.get(key));
        String status = (String)row.get("status");
        String visibility = (String)row.get("visibility");
        boolean available = "AVAILABLE".equals(status) && "PUBLIC".equals(visibility);
        row.put("available", available);
        row.put("editable", Objects.equals(row.get("sellerId"), viewer()) && !"RESTRICTED".equals(visibility)
                && ("AVAILABLE".equals(status) || "REPOST_REQUIRED".equals(status)));
        if (!available) row.put("reason", switch (status) {
            case "SOLD" -> "已售";
            case "RESERVED" -> "占用中";
            case "REPOST_REQUIRED" -> "待核实重发";
            default -> "已下架";
        });
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String,Object> detail(String id) {
        Product p = mapper.findDetail(id);
        require(p != null, "CONFLICT", "商品已被预订、已售或已下架");
        var row = map("productId", p.productId, "priceFen", p.priceFen, "title", p.title,
                "priceVersion", p.priceVersion, "campus", p.campus, "deliveryArea", p.deliveryArea,
                "sellerId", p.sellerId, "conditionDescription", p.conditionDescription,
                "imageIds", p.imageRefs.stream().map(s -> s.substring(s.lastIndexOf('/') + 1)).toList(),
                "categoryId", p.categoryId, "visibility", p.visibility.name(), "status", p.saleStatus.name(),
                "favorite", viewer() != null && mapper.favorite(viewer(), id) != null, "publishedAt", p.publishedAt);
        enrich(row, accounts.publicProfile(p.sellerId));
        return row;
    }

    private Map<String,Object> cards(Map<String,Object> page) {
        var rows = MarketMapperImpl.items(page);
        var ids = rows.stream().map(row -> (String)row.get("sellerId")).distinct().toList();
        var profiles = accounts.publicProfiles(ids);
        for (Map<String,Object> row : rows) {
            String sellerId = (String)row.get("sellerId");
            enrich(row, profiles.get(sellerId));
            attachCover(row);
            row.put("favorite", truth(row.get("favorite")));
            row.put("sellerHidden", truth(row.get("sellerHidden")));
        }
        return page;
    }

    private boolean truth(Object value) {
        return Boolean.TRUE.equals(value) || (value instanceof Number n && n.intValue() == 1);
    }

    static void attachCover(Map<String,Object> row) {
        Object all = row.remove("imageList");
        Object first = row.get("coverId");
        row.put("imageIds", all == null ? first == null ? List.of() : List.of(first) : Arrays.asList(all.toString().split(",")));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String,Object> favorites() { return cards(mapper.favorites(actor())); }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String,Object> manage(boolean inspect, Map<String,String> input) {
        String actor = actor();
        if (inspect) require(admin(), "FORBIDDEN", "仅管理员可查阅商品治理清单");
        Map<String,String> filters = new TreeMap<>();
        filters.put("viewer", actor);
        for (String field : List.of("status", "productId", "visibility", "keyword")) {
            String val = input.get(field);
            if (val != null && !val.isBlank()) filters.put(field, val.strip());
        }
        String visibility = filters.get("visibility"), status = filters.get("status");
        field(visibility == null || "UNLISTED".equals(visibility) || Arrays.stream(Visibility.values()).anyMatch(v -> v.name().equals(visibility)),
                "visibility", "展示状态无效");
        field(status == null || Arrays.stream(SaleStatus.values()).anyMatch(v -> v.name().equals(status)),
                "status", "交易状态无效");
        return cards(inspect ? mapper.inspectProducts(filters) : mapper.myProducts(filters));
    }
}
