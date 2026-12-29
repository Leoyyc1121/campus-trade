package campus.market;

import campus.common.*;
import org.springframework.stereotype.Repository;

import java.util.*;
import java.util.stream.Collectors;

import static campus.common.Support.*;

@Repository
class MarketMapperImpl implements MarketMapper {
    private final DbExecutor db;
    private final Pages pages;

    MarketMapperImpl(DbExecutor db, Pages pages) { this.db = db; this.pages = pages; }

    @Override public Product lockProduct(String id) {
        Product p = db.selectOne("Market.lockProduct", id);
        require(p != null, "CONFLICT", "商品不存在或已失效");
        p.priorStatus = p.saleStatus;
        p.priorVersion = p.priceVersion;
        return p;
    }

    @Override public String productSeller(String id) { return db.selectOne("Market.productSeller", id); }
    @Override public String occupyingOrder(String id) { return db.selectOne("Market.occupyingOrder", id); }
    @Override public String reservedBy(String id) { return db.selectOne("Market.reservedBy", id); }

    @Override public Product findDetail(String id) {
        Product p = db.selectOne("Market.findDetail", id);
        if (p != null) p.imageRefs = imageRefs(id);
        return p;
    }

    @Override public List<String> imageRefs(String product) { return db.selectList("Market.imageRefs", product); }
    @Override public Category category(String id) { return db.selectOne("Market.category", id); }

    @Override public Map<String,Object> categories(String parentId) {
        List<Category> rows = db.selectList("Market.categories", parentId);
        return pages.page("category:" + parentId, rows, Category::categoryId);
    }

    // 先冻结有序 ID，再按本页取商品与图片，不把目录中的所有大字段拉入内存。
    private Map<String,Object> pageById(String scope, String idsKey, Object params, String rowsKey, Object extra) {
        List<String> ids = db.selectList("Market." + idsKey, params);
        Map<String,Object> page = new LinkedHashMap<>(pages.page(scope, ids, id -> id));
        List<?> keys = (List<?>)page.get("items");
        page.putIfAbsent("total", ids.size());
        if (!keys.isEmpty()) {
            List<Map<String,Object>> rows = db.selectList("Market." + rowsKey, map("ids", keys, "extra", extra));
            page.put("items", rows);
        }
        return page;
    }

    @Override public Map<String,Object> search(SearchCriteria q) {
        String scope = json(Arrays.asList("products", q.keyword(), q.categoryId(), q.campus(),
                q.minPriceFen(), q.maxPriceFen(), q.sort()));
        return pageById(scope, "search", q, "productCards", map("publicOnly", true, "viewer", viewer()));
    }

    @Override public Map<String,Object> favorites(String actor) {
        return pageById("favorites:" + actor, "favorites", actor, "productCards", map("viewer", actor));
    }

    @Override public Map<String,Object> myProducts(Map<String,String> q) {
        return pageById("myProducts:" + json(q), "myProducts", q, "productCards", map("own", true, "viewer", actor()));
    }

    @Override public Map<String,Object> inspectProducts(Map<String,String> q) {
        return pageById("moderation:" + json(q), "inspectProducts", q, "productCards", map("admin", true, "viewer", actor()));
    }

    @Override public Favorite favorite(String actor, String product) {
        return db.selectOne("Market.favorite", map("actor", actor, "product", product));
    }
    @Override public int insertFavorite(Favorite favorite) { return db.insert("Market.insertFavorite", favorite); }
    @Override public int deleteFavorite(String actor, String product) {
        return db.delete("Market.deleteFavorite", map("actor", actor, "product", product));
    }

    @Override public int saveProduct(Product p) {
        if (p.priorStatus == null) return db.insert("Market.insertProduct", p);
        return db.update("Market.saveProduct", p);
    }

    @Override public void moderate(VisibilityCommand cmd, String actor) {
        db.insert("Market.moderate", map("id", id("G"), "cmd", cmd, "actor", actor, "at", now(),
                "source", cmd.caseId() == null ? requestId() : cmd.caseId()));
    }

    @Override public void saveImages(List<ProductImage> rows) {
        // 序号可以整体变化，删的是展示关联，原文件及快照内的不可变引用仍然保留。
        db.delete("Market.detachImages", rows.get(0).productId);
        require(db.insert("Market.saveImages", map("rows", rows)) == rows.size(), "CONFLICT", "图片保存失败");
    }

    @Override public void stage(StoredImage image) { db.insert("Market.stage", image); }
    @Override public StoredImage image(String id, boolean forUpdate) {
        return db.selectOne("Market.image", map("id", id, "lock", forUpdate));
    }
    @Override public String imageOwner(String id) { return db.selectOne("Market.imageOwner", id); }
    @Override public void retain(String id) {
        require(db.update("Market.retain", id) == 1, "CONFLICT", "照片已绑定或已过期");
    }
    @Override public List<StoredImage> expired() { return db.selectList("Market.expired", now()); }
    @Override public void removeUpload(String id) { db.delete("Market.removeUpload", id); }
    @Override public boolean listingVisible(String id, String actor, boolean admin) {
        return db.selectOne("Market.listingVisible", map("id", id, "actor", actor, "admin", admin));
    }
    @Override public boolean evidenceVisible(String id, String actor) {
        return db.selectOne("Market.evidenceVisible", map("id", id, "actor", actor));
    }

    @Override public Conversation findChat(String product, String buyer) {
        return db.selectOne("Market.findChat", map("product", product, "buyer", buyer));
    }
    @Override public Conversation chat(String id, boolean forUpdate) {
        return db.selectOne("Market.chat", map("id", id, "lock", forUpdate));
    }
    @Override public void saveChat(Conversation chat) { db.insert("Market.saveChat", chat); }
    @Override public void updateFold(Conversation chat, String actor) {
        db.update("Market.updateFold", map("id", chat.conversationId, "actor", actor, "folded", chat.foldedBy.contains(actor)));
    }
    @Override public Map<String,Object> chats(String actor) {
        return pageById("chats:" + actor, "chatIds", actor, "chatCards", map("viewer", actor));
    }

    @Override public Map<String,Object> history(Conversation chat, String actor) {
        String id = chat.conversationId;
        Map<String,Object> page = pageById("history:" + actor + ":" + id, "messageIds", id, "messages", map("viewer", actor, "chat", id));
        Map<String,Object> details = db.selectOne("Market.chatCards", map("ids", List.of(id), "extra", map("viewer", actor)));
        page.putAll(details);
        return page;
    }
    @Override public Message originalMessage(Message msg) { return db.selectOne("Market.originalMessage", msg); }
    @Override public int saveMessage(Message msg) { return db.insert("Market.saveMessage", msg); }
    @Override public String productEvidence(String actor, String productId) {
        return db.selectOne("Market.productEvidence", map("actor", actor, "id", productId));
    }
    @Override public String messageEvidence(String actor, String conversationId, String messageId) {
        return db.selectOne("Market.messageEvidence", map("actor", actor, "chat", conversationId, "msg", messageId));
    }

    @Override public Map<String,Object> myOffers(String actor, String side, String productId, String offerId) {
        var params = map("actor", actor, "side", side, "product", productId, "offer", offerId);
        var page = pageById("offers:" + json(params), "offerIds", params, "offerCards", actor);
        var rows = items(page);
        if (!rows.isEmpty()) {
            List<String> ids = rows.stream().map(r -> (String)r.get("offerId")).toList();
            List<OfferRound> rounds = db.selectList("Market.rounds", map("ids", ids));
            var grouped = rounds.stream().collect(Collectors.groupingBy(OfferRound::offerId));
            rows.forEach(r -> r.put("rounds", grouped.get(r.get("offerId"))));
        }
        return page;
    }

    @SuppressWarnings("unchecked")
    static List<Map<String,Object>> items(Map<String,Object> page) { return (List<Map<String,Object>>)page.get("items"); }

    @Override public BargainOffer lockOffer(String id) {
        BargainOffer offer = db.selectOne("Market.lockOffer", id);
        require(offer != null, "CONFLICT", "议价不存在");
        offer.current = db.selectOne("Market.currentRound", offer);
        offer.priorRound = offer.activeRoundNo;
        return offer;
    }
    @Override public String offerProduct(String id) { return db.selectOne("Market.offerProduct", id); }
    @Override public List<BargainOffer> openOffers(String productId) {
        List<BargainOffer> offers = db.selectList("Market.openOffers", productId);
        for (BargainOffer offer : offers) offer.priorRound = offer.activeRoundNo;
        return offers;
    }
    @Override public int appendRound(OfferRound r) { return db.insert("Market.appendRound", r); }
    @Override public int saveOffer(BargainOffer offer) {
        return offer.priorRound == 0 ? db.insert("Market.insertOffer", offer) : db.update("Market.saveOffer", offer);
    }
}
