package campus.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.security.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.web.context.request.*;

public final class Support {
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules()
        .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private static final SecureRandom RNG = new SecureRandom();
    private Support() {}
    public static final Set<String> CAMPUSES=Set.of("东区","南区","西区","北区");
    public static String token(int bytes) {
        byte[] value=new byte[bytes]; RNG.nextBytes(value);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }
    public static byte[] digest(String value) {
        try {return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));}
        catch(NoSuchAlgorithmException ex){throw new IllegalStateException(ex);}
    }
    public static String id(String prefix){return prefix+token(15);}
    public static Instant now(){return Instant.now().truncatedTo(ChronoUnit.SECONDS);}
    static HttpServletRequest request(){
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes a ? a.getRequest() : null;
    }
    private static String attr(String name){return request()==null?null:(String)request().getAttribute("campus."+name);}
    public static String viewer(){return attr("userId");}
    public static String actor(){
        String id=viewer(); require(id!=null,"SESSION_EXPIRED","请重新登录"); return id;
    }
    public static String sessionId(){return attr("sessionId");}
    public static boolean admin(){return "ADMIN".equals(attr("role"));}
    public static String requestId(){return attr("requestId");}
    public static void checkProfileOwner(String userId){
        String subject=actor();
        if(userId==null||subject.equals(userId))return;
        if(userId.matches("U[a-zA-Z0-9_-]{1,31}"))request().setAttribute("campus.deniedProfile",userId);
        throw new BizException("FORBIDDEN","只可维护本人资料");
    }
    public static void require(boolean condition,String code,String message){
        if(!condition) throw new BizException(code,message);
    }
    public static void field(boolean condition,String field,String message){
        if(!condition) throw new BizException("INVALID_FIELD",message,field);
    }
    // 仅检查公开文本中的明确账号或联系方式。商品编号、ISBN 等长数字不作电话号码处理。
    private static final java.util.regex.Pattern CONTACT = java.util.regex.Pattern.compile(
        "(?i)(?<![A-Za-z0-9])demo(?:10[1-9]|1[1-3][0-9]|140|90[12])(?![A-Za-z0-9])"
        +"|(?<![0-9])1[3-9][0-9][ -]?[0-9]{4}[ -]?[0-9]{4}(?![0-9])"
        +"|[A-Za-z0-9._%+-]@[A-Za-z0-9.-]+[.][A-Za-z]{2,}");
    public static void checkPublicText(String value,String fieldName){
        field(value==null||!CONTACT.matcher(value).find(),fieldName,"请勿公开校园账号或联系方式");
    }
    public static String text(String value,String name,int max){
        field(value!=null&&!value.isBlank()&&value.length()<=max,name,"请填写有效内容，限 "+max+" 字符");
        return value.strip();
    }
    public static Map<String,Object> map(Object... kv){
        Map<String,Object> out=new LinkedHashMap<>();
        for(int i=0;i<kv.length;i+=2)out.put((String)kv[i],kv[i+1]);
        return out;
    }
    public static String json(Object data) {
        try { return MAPPER.writeValueAsString(data); }
        catch(Exception e){throw new IllegalArgumentException("无法序列化数据",e);}
    }
}
