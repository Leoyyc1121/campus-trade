package campus.common;

public record ApiResult(String code, String message, String requestId, Object data, String field) {
    public static ApiResult ok(Object data) { return new ApiResult("OK","",Support.requestId(),data,null); }
    public static ApiResult pending(Object data) { return new ApiResult("PENDING","结果确认中",Support.requestId(),data,null); }
}
