package campus.market;

import java.util.Set;
import static campus.common.Support.CAMPUSES;

record SearchCriteria(String keyword, String categoryId, String campus, Long minPriceFen, Long maxPriceFen,
                      int pageNumber, String sort) {

    boolean validate() {
        return invalidField() == null;
    }

    String invalidField() {
        if (pageNumber < 1) return "page";
        if (keyword != null && keyword.length() > 512) return "keyword";
        if (categoryId != null && categoryId.length() > 32) return "categoryId";
        if (campus != null && !campus.isBlank() && !CAMPUSES.contains(campus)) return "campus";
        if (minPriceFen != null && (minPriceFen < 0 || minPriceFen > ListingDraft.MAX_PRICE)) return "minPriceFen";
        if (maxPriceFen != null && (maxPriceFen < 0 || maxPriceFen > ListingDraft.MAX_PRICE ||
                (minPriceFen != null && maxPriceFen < minPriceFen))) return "maxPriceFen";
        return Set.of("price", "priceDesc", "latest", "oldest").contains(sort) ? null : "sort";
    }

    private boolean contains(String value) {
        return value.toLowerCase(java.util.Locale.ROOT).contains(keyword.toLowerCase(java.util.Locale.ROOT));
    }

    // SQL 负责用分类的父编号展开一级分类，其余条件均按交集匹配。
    boolean matches(Product p) {
        return p.available()
                && (categoryId == null || categoryId.equals(p.categoryId) || categoryId.equals(p.parentCategoryId))
                && (campus == null || campus.isBlank() || campus.equals(p.campus))
                && (minPriceFen == null || p.priceFen >= minPriceFen)
                && (maxPriceFen == null || p.priceFen <= maxPriceFen)
                && (keyword == null || contains(p.title) || contains(p.conditionDescription));
    }
}
