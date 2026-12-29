package campus.market;

import java.util.List;
import static campus.common.Support.CAMPUSES;
import static campus.common.Support.field;
import static campus.common.Support.checkPublicText;

record ListingDraft(String title, String categoryId, String conditionDescription, Long priceFen,
                    String campus, String deliveryArea, List<String> imageIds,
                    Integer priceVersion, Boolean repost) {
    static final int MAX_PRICE = 9_999_999;

    void validate(boolean creating) {
        if (creating || title != null) text(title, "title", 128);
        if (creating || categoryId != null) text(categoryId, "categoryId", 32);
        if (creating || deliveryArea != null) text(deliveryArea, "deliveryArea", 128);
        if (creating || conditionDescription != null) text(conditionDescription, "conditionDescription", 65_535);
        checkPublicText(title,"title");
        checkPublicText(conditionDescription,"conditionDescription");
        checkPublicText(deliveryArea,"deliveryArea");
        if (creating || campus != null)
            field(campus != null && CAMPUSES.contains(campus), "campus", "请选择有效校区");
        if (creating || priceFen != null)
            field(priceFen != null && priceFen > 0 && priceFen <= MAX_PRICE, "priceFen", "标价须为 0.01～99999.99 元");
        if (!creating)
            field(priceVersion != null && priceVersion >= 1, "priceVersion", "请携带原标价版本");
        if (creating || imageIds != null)
            field(imageIds != null && !imageIds.isEmpty() && imageIds.size() <= 6, "imageIds", "请按顺序提交 1～6 张照片");
    }

    static void text(String v, String key, int limit) {
        field(v != null && !v.isBlank(), key, "请填写此项");
        int length = limit == 65_535 ? v.getBytes(java.nio.charset.StandardCharsets.UTF_8).length
                                      : v.codePointCount(0, v.length());
        field(length <= limit, key, limit == 65_535 ? "正文超出存储长度" : "最多 " + limit + " 个字符");
    }
}
