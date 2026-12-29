package campus.common;

import java.util.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.*;
import org.springframework.web.multipart.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.dao.*;
import static campus.common.Support.*;

@RestControllerAdvice
public class Errors {
    private final Audit audit;
    public Errors(Audit audit){this.audit=audit;}
    @ExceptionHandler(BizException.class)
    public ResponseEntity<ApiResult> reject(BizException e,HttpServletRequest req){
        int status=switch(e.code){
            case "AUTH_FAILED","SESSION_EXPIRED","UNAUTHORIZED"->401;
            case "FORBIDDEN"->403;
            case "NOT_FOUND"->404;
            case "INVALID_FIELD"->422;
            case "UNAVAILABLE"->503;
            case "PENDING"->202;
            default->409;
        };
        if(status==403||"AUTH_FAILED".equals(e.code)||
           (status==401 && !("GET".equals(req.getMethod()) && "/api/v1/me/profile".equals(req.getRequestURI())))){
            String path=req.getRequestURI();
            String id=Arrays.stream(path.split("/")).filter(x->x.matches("[A-Z][a-zA-Z0-9_-]{1,31}")).findFirst().orElse("API");
            if(req.getAttribute("campus.deniedProfile") instanceof String target)id=target;
            audit.log("ACCESS",id,e.code,requestId());
        }
        return ResponseEntity.status(status).body(new ApiResult(e.code,e.getMessage(),requestId(),null,e.field));
    }
    @ExceptionHandler({HttpMessageNotReadableException.class,MultipartException.class,ServletRequestBindingException.class,
        MethodArgumentTypeMismatchException.class,IllegalArgumentException.class,java.time.DateTimeException.class,DataIntegrityViolationException.class})
    public ResponseEntity<ApiResult> invalid(Exception ex,HttpServletRequest r){
        String name=ex instanceof MultipartException?"file":"input";
        if(ex.getCause() instanceof com.fasterxml.jackson.databind.JsonMappingException m&&!m.getPath().isEmpty())name=m.getPath().get(0).getFieldName();
        return reject(new BizException("INVALID_FIELD","输入格式或取值不符合要求",name),r);
    }
    @ExceptionHandler({TransientDataAccessException.class,org.springframework.transaction.CannotCreateTransactionException.class})
    public ResponseEntity<ApiResult> busy(Exception e,HttpServletRequest r){
        return reject(new BizException("UNAVAILABLE","服务繁忙，请按原请求号重试"),r);
    }
}
