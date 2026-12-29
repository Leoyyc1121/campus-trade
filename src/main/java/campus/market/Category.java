package campus.market;

record Category(String categoryId, String name, int level, String parentId) {
    boolean allowsListing(String validParentId) {
        return level == 2 && parentId != null && parentId.equals(validParentId);
    }
}
