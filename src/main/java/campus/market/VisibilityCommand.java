package campus.market;

/** 只有跨子系统裁决才能指定案件号。公开入口只取路径中的商品号。 */
public record VisibilityCommand(String productId, String action, String reason, String caseId) {}
