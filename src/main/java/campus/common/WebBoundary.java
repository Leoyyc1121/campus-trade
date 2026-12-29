package campus.common;

import campus.account.AccountController;
import jakarta.servlet.http.*;
import java.net.URI;
import java.time.Duration;
import java.util.*;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.*;
import org.springframework.web.servlet.config.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;
import org.springframework.web.bind.annotation.*;
import org.springframework.core.MethodParameter;
import org.springframework.http.converter.*;
import java.lang.reflect.Type;
import static campus.common.Support.*;

@Component
public class WebBoundary implements WebMvcConfigurer, HandlerInterceptor {
    private final AccountController accounts;
    private final Health health;
    public WebBoundary(AccountController accounts, Health health){this.accounts=accounts;this.health=health;}
    public void addInterceptors(InterceptorRegistry registry){registry.addInterceptor(this).addPathPatterns("/api/**");}
    private static String cookie(HttpServletRequest r,String key) {
        if(r.getCookies()!=null)for(Cookie c:r.getCookies())if(key.equals(c.getName())) return c.getValue();
        return null;
    }
    public static void cookie(HttpServletResponse res,String name,String value,boolean secret,int seconds){
        res.addHeader("Set-Cookie",ResponseCookie.from(name,value).secure(true).httpOnly(secret)
                .sameSite("Strict").path("/").maxAge(Duration.ofSeconds(seconds)).build().toString());
    }
    public boolean preHandle(HttpServletRequest r,HttpServletResponse res,Object handler){
        res.setHeader("Cache-Control","no-store");
        res.setHeader("X-Content-Type-Options","nosniff");
        r.setAttribute("timing",System.nanoTime());
        String trace=r.getHeader("X-Request-Id");
        boolean valid=trace!=null&&trace.matches("[a-zA-Z0-9_.:-]{1,32}");
        r.setAttribute("campus.requestId",valid?trace:id("Q"));
        String path=r.getRequestURI();
        if(path.equals("/api/v1/callbacks/payments"))return true;
        String csrf=cookie(r,"XSRF-TOKEN");
        if(csrf==null)cookie(res,"XSRF-TOKEN",token(24),false,86400);
        String raw=cookie(r,"CAMPUS");
        if(raw!=null){
            var session=accounts.session(raw);
            if(session!=null) {
                r.setAttribute("campus.userId",session.get("userId"));
                r.setAttribute("campus.role",session.get("role"));
                r.setAttribute("campus.sessionId",session.get("sessionId"));
            }
        }
        if(!Set.of("GET","HEAD").contains(r.getMethod())){
            String origin=r.getHeader("Origin");
            require(("https://"+r.getHeader("Host")).equalsIgnoreCase(origin)
                &&csrf!=null&&csrf.equals(r.getHeader("X-CSRF-Token")),"FORBIDDEN","请刷新页面后再提交");
            field(valid,"X-Request-Id","请使用有效请求号");
            if(!path.equals("/api/v1/sessions")&&!path.equals("/api/v1/sessions/current"))actor();
        }
        if(path.startsWith("/api/v1/admin/")){actor();require(admin(),"FORBIDDEN","需要管理权限");}
        return true;
    }
    public void afterCompletion(HttpServletRequest r,HttpServletResponse res,Object handler,Exception ex){
        if(r.getAttribute("timing") instanceof Long start)health.sample(r.getRequestURI(),System.nanoTime()-start);
    }
}

@ControllerAdvice
class RequestKeys extends RequestBodyAdviceAdapter {
    public boolean supports(MethodParameter p, Type t,Class<? extends HttpMessageConverter<?>> c){
        return p.getContainingClass().getPackageName().startsWith("campus.");
    }
    public Object afterBodyRead(Object value,HttpInputMessage input,MethodParameter p,Type t,Class<? extends HttpMessageConverter<?>> c){
        Object key=null;
        if(value instanceof Map<?,?> m)key=m.get("requestKey");
        else if(value.getClass().isRecord()) for(var f:value.getClass().getRecordComponents()){
            if("requestKey".equals(f.getName()))try{
                var method=f.getAccessor();method.trySetAccessible();key=method.invoke(value);
            }catch(ReflectiveOperationException e){throw new IllegalStateException(e);}
        }
        field(key==null||key.equals(requestId()),"requestKey","请求号与正文不符");
        return value;
    }
}
