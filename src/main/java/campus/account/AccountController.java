package campus.account;

import campus.common.*;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.beans.factory.annotation.Value;
import java.nio.file.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.*;
import static campus.common.Support.*;

@RestController
@RequestMapping("/api/v1")
public class AccountController {
    private final AuthenticationControl authentication;
    private final ProfileControl profile;
    private static final Logger log=LoggerFactory.getLogger(AccountController.class);
    private final AccountMapper mapper;
    private final TransactionTemplate delivery;
    private final Pages pages;
    @Value("${campus.notice-pause}") String pause;
    AccountController(AuthenticationControl a,ProfileControl p,AccountMapper m, Pages pages, PlatformTransactionManager tx){
        delivery=new TransactionTemplate(tx);
        delivery.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        authentication=a;profile=p;mapper=m;this.pages=pages;
    }
    @PostMapping("/sessions")
    public ApiResult login(@RequestBody LoginRequest input,HttpServletResponse response){
        var view=authentication.authenticate(input);
        WebBoundary.cookie(response,"CAMPUS",view.token(),true,28800);
        WebBoundary.cookie(response,"XSRF-TOKEN",token(24),false,86400);
        return ApiResult.ok(own(view.userId(),view.role()));
    }
    @DeleteMapping("/sessions/current")
    public ApiResult logout(HttpServletResponse response){
        if(sessionId()!=null)authentication.logout(sessionId());
        WebBoundary.cookie(response,"CAMPUS","",true,0);
        return ApiResult.ok(map("revoked",true));
    }
    private Map<String,Object> own(String user,String role){
        var v=publicProfile(user);v.put("role",role);return v;
    }
    @GetMapping("/me/profile")
    public ApiResult myProfile(@RequestParam(required=false) String userId){
        String caller=actor();
        checkProfileOwner(userId);
        return ApiResult.ok(own(caller,admin()?"ADMIN":"STUDENT"));
    }
    @PostMapping("/me/profile/preview")
    public ApiResult preview(@RequestBody ProfileDraft input){return ApiResult.ok(profile.previewOwn(input));}
    @PutMapping("/me/profile")
    public ApiResult saveProfile(@RequestBody ProfileDraft input){return ApiResult.ok(profile.saveOwn(input));}
    @GetMapping("/me/notifications")
    public ApiResult inbox(){
        var items=mapper.findInbox(actor());
        items.forEach(n->n.put("read","1".equals(String.valueOf(n.remove("isRead")))));
        return ApiResult.ok(pages.page("inbox",items,n->(String)n.get("eventId")));
    }
    @PutMapping("/me/notifications/{eventId}/read")
    public ApiResult readNotice(@PathVariable String eventId){
        var key=map("id",eventId,"user",actor());
        Notification notice=mapper.one("notice",key);
        require(notice!=null,"FORBIDDEN","无权查看提醒");
        key.put("at",notice.markRead(actor()));
        mapper.write("read",key);
        return ApiResult.ok(map("read",true));
    }
    public Map<String,Object> session(String raw){
        LoginSession session=mapper.one("session",map("value",digest(raw)));
        if(session==null)return null;
        if(!session.validate(now())){
            if("EXPIRED".equals(session.expire(now()).status()))mapper.write("expire",session.sessionId());
            return null;
        }
        User u=mapper.byUser(session.userId());
        return u!=null&&u.allowsAccess("SESSION")?map("userId",u.userId(),"role",u.role(),"sessionId",session.sessionId()):null;
    }
    public Map<String,Object> publicProfile(String userId){return profile.publicProfile(userId);}
    public Map<String,Map<String,Object>> publicProfiles(Collection<String> ids){
        return profile.publicProfiles(ids);
    }

    // 登记与业务同事务，提交后另开事务尝试立即投递。投递失败保留待发记录。
    @Transactional
    public void emit(TradeEvent event){
        Notification item=Notification.emit(event);
        mapper.saveNotice(item);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
            @Override public void afterCommit(){
                try{
                    if(!Files.exists(Path.of(pause)))
                        delivery.executeWithoutResult(status->mapper.write("deliver",item));
                }catch(RuntimeException e){
                    log.warn("提醒暂未投递，等待重试，事件号 {}",item.eventId());
                }
            }
        });
    }
    @Scheduled(fixedDelay=15000)
    @Transactional
    public void deliverPending(){
        boolean blocked=Files.exists(Path.of(pause));
        for(Notification item:mapper.pending(500))if(item.retry(now()))mapper.write(blocked?"postpone":"deliver",item);
    }
}
