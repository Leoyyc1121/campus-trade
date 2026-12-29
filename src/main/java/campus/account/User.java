package campus.account;

import java.time.Instant;
import static campus.common.Support.*;

public record User(String userId,String subjectId,String role,String status,Instant createdAt) {
    static User bindIdentity(String subject){return new User(id("U"),subject,"STUDENT","ACTIVE",now());}
    boolean allowsAccess(String action){return "ACTIVE".equals(status)&&(!"ADMIN".equals(action)||"ADMIN".equals(role));}
}
record VerificationRecord(String requestId,String userId,String subjectId,String result,Instant verifiedAt) {
    static VerificationRecord recordResult(IdentityReply reply){
        return new VerificationRecord(reply.requestId(),null,reply.subjectId(),reply.eligible()?"SUCCESS":"FAILED",reply.verifiedAt());
    }
    VerificationRecord bind(User user){return new VerificationRecord(requestId,user.userId(),subjectId,result,verifiedAt);}
}
record LoginSession(String sessionId,String userId,byte[] tokenHash,Instant expiresAt,String status) {
    static LoginSession issue(User user,String token){
        return new LoginSession(id("S"),user.userId(),digest(token),now().plusSeconds(28800),"ACTIVE");
    }
    boolean validate(Instant time){return "ACTIVE".equals(status)&&time.isBefore(expiresAt);}
    LoginSession expire(Instant at){return !at.isBefore(expiresAt)&&"ACTIVE".equals(status)?with("EXPIRED"):this;}
    LoginSession revoke(){return "ACTIVE".equals(status)?with("REVOKED"):this;}
    private LoginSession with(String value){return new LoginSession(sessionId,userId,tokenHash,expiresAt,value);}
}
record LoginRequest(String account,String credential,String nickname){}
record IdentityReply(String requestId,String subjectId,boolean eligible,Instant verifiedAt){}
record SessionView(String userId,String role,String token){}
record ProfileDraft(String nickname,String campus,String userId){
    ProfileDraft(String nickname,String campus){this(nickname,campus,null);}
    void checkOwner(){
        checkProfileOwner(userId);
    }
}
record UserProfile(String userId,String nickname,String campus,Instant updatedAt) {
    UserProfile preview(ProfileDraft draft){
        String name=text(draft.nickname(),"nickname",64);
        checkPublicText(name,"nickname");
        field(!name.matches(".*(?:[0-9]{7,}|@).*"),"nickname","公开昵称请勿包含联系方式或账号");
        field(draft.campus()!=null&&CAMPUSES.contains(draft.campus()),"campus","请选择校区");
        return new UserProfile(userId,name,draft.campus(),updatedAt);
    }
    UserProfile update(ProfileDraft draft){
        var checked=preview(draft);
        return new UserProfile(userId,checked.nickname(),checked.campus(),now());
    }
}
