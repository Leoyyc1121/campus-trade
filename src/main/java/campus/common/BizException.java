package campus.common;

public class BizException extends RuntimeException {
    public final String code,field;
    public BizException(String code, String message) { this(code,message,null); }
    public BizException(String code, String message,String field) {
        super(message); this.code=code; this.field=field;
    }
    public String getCode(){return code;}
}
