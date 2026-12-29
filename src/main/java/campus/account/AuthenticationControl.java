package campus.account;
import campus.common.*;
import campus.governance.GovernanceController;
import org.springframework.stereotype.Service;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.context.annotation.Lazy;
import org.springframework.transaction.support.TransactionTemplate;
import static campus.common.Support.*;

@Service
class AuthenticationControl {
    private final AccountMapper mapper;
    private final CampusIdentityGateway campus;
    private final GovernanceController governance;
    private final TransactionTemplate transaction;

    AuthenticationControl(AccountMapper mapper,CampusIdentityGateway campus,@Lazy GovernanceController governance,TransactionTemplate tx){
        this.mapper=mapper;this.campus=campus;this.governance=governance;this.transaction=tx;
    }
    SessionView authenticate(LoginRequest req){
        field(req.account()!=null&&!req.account().isBlank()&&req.account().length()<=96,"account","请输入演示账号");
        field(req.credential()!=null&&!req.credential().isEmpty()&&req.credential().length()<=128,"credential","请输入演示凭据");
        if(req.nickname()!=null&&!req.nickname().isBlank()){
            new UserProfile(null,null,null,null).preview(new ProfileDraft(req.nickname(),"东区"));
            field(!req.nickname().equalsIgnoreCase(req.account()),"nickname","公开昵称不可使用校园账号");
        }
        IdentityReply reply;
        try{reply=campus.verify(req);}
        catch(BizException e){mapper.write("verification",new VerificationRecord(requestId(),null,null,"UNAVAILABLE",now()));throw e;}
        var record=VerificationRecord.recordResult(reply);
        if(!reply.eligible()){
            mapper.write("verification",record);
            throw new BizException("AUTH_FAILED","请核对认证信息");
        }
        try{
            return transaction.execute(status -> issue(record,bindAccount(record,req.nickname())));
        }catch(ConcurrentBinding conflict){
            // 并发首登的唯一键竞争已使本事务回滚，在新事务中签发独立会话。
            return transaction.execute(status -> {
                User existing=mapper.bySubject(record.subjectId());
                require(existing!=null,"UNAVAILABLE","请稍后重新认证");
                return issue(record,existing);
            });
        }
    }
    private SessionView issue(VerificationRecord record, User u){
        require(u.allowsAccess("LOGIN"),"AUTH_FAILED","请核对认证信息");
        mapper.write("verification",record.bind(u));
        String token=token(32);
        require(mapper.insertSession(LoginSession.issue(u,token))==1,"UNAVAILABLE","会话签发失败，请重试");
        return new SessionView(u.userId(),u.role(),token);
    }
    private static final class ConcurrentBinding extends RuntimeException{
        ConcurrentBinding(DuplicateKeyException e){super(e);}
    }
    User bindAccount(VerificationRecord record,String nickname){
        User u=mapper.bySubject(record.subjectId());
        if(u!=null)return u;
        u=User.bindIdentity(record.subjectId());
        try{mapper.insertAccount(u);}
        catch(DuplicateKeyException e){throw new ConcurrentBinding(e);}
        String name=nickname==null||nickname.isBlank()?"校园同学":nickname.strip();
        mapper.write("initialize",map("userId",u.userId(),"nickname",name));
        governance.initCredit(u.userId());
        return u;
    }
    void logout(String sessionId){mapper.write("revoke",sessionId);}
}
