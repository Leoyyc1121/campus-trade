package campus.market;

import java.util.List;
import java.util.Map;

/** 商品子系统的持久化边界。加锁操作与相应写入共享调用方事务。 */
interface MarketMapper {
    Product lockProduct(String id);
    String productSeller(String productId);
    String reservedBy(String productId);
    String occupyingOrder(String productId);
    Product findDetail(String id);
    List<String> imageRefs(String product);
    Category category(String id);
    Map<String,Object> categories(String parentId);
    Map<String,Object> search(SearchCriteria q);
    Map<String,Object> favorites(String actor);
    Map<String,Object> myProducts(Map<String,String> q);
    Map<String,Object> inspectProducts(Map<String,String> q);
    Favorite favorite(String actor, String product);
    int insertFavorite(Favorite favorite);
    int deleteFavorite(String userId, String productId);
    int saveProduct(Product p);
    void moderate(VisibilityCommand cmd, String actor);
    void saveImages(List<ProductImage> rows);
    void stage(StoredImage image);
    StoredImage image(String id, boolean forUpdate);
    String imageOwner(String id);
    void retain(String id);
    List<StoredImage> expired();
    void removeUpload(String imageId);
    boolean listingVisible(String id, String actor, boolean admin);
    boolean evidenceVisible(String id, String actor);

    Conversation findChat(String product, String buyer);
    Conversation chat(String id, boolean forUpdate);
    void saveChat(Conversation chat);
    void updateFold(Conversation chat, String actor);
    Map<String,Object> chats(String actor);
    Map<String,Object> history(Conversation chat, String actor);
    Message originalMessage(Message msg);
    int saveMessage(Message msg);
    String productEvidence(String actor, String productId);
    String messageEvidence(String actor, String conversationId, String messageId);

    Map<String,Object> myOffers(String actor, String side, String productId, String offerId);
    BargainOffer lockOffer(String offerId);
    String offerProduct(String offerId);
    List<BargainOffer> openOffers(String productId);
    int appendRound(OfferRound r);
    int saveOffer(BargainOffer offer);
}
