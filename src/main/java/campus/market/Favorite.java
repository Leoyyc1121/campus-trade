package campus.market;

import java.time.Instant;
import static campus.common.Support.*;

record Favorite(String userId, String productId, Instant createdAt) {
    static Favorite add(String userId, String productId) {
        return new Favorite(userId, productId, now());
    }
    void remove(String actor) {
        require(userId.equals(actor), "FORBIDDEN", "只能移除本人收藏");
    }
}
