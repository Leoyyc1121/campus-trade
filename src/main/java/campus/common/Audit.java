package campus.common;

import org.springframework.stereotype.Component;
import static campus.common.Support.*;

@Component
public class Audit {
    private final DbExecutor db;
    public Audit(DbExecutor db){this.db=db;}
    public static void markVerifiedPaymentService(){
        if (request()!=null) request().setAttribute("campus.verifiedPayment", Boolean.TRUE);
    }
    private static String actorKind(String user){
        if(user!=null) return admin()?"ADMIN":"STUDENT";
        if(requestId()==null || (request()!=null && Boolean.TRUE.equals(request().getAttribute("campus.verifiedPayment")))) return "SYSTEM";
        return "VISITOR";
    }
    public void log(String objectType,String objectId,String action,String sourceRef){
        String user=viewer();
        db.insert("Common.audit",map("id",id("L"),"actor",user,"kind",actorKind(user),
            "type",objectType,"ref",objectId,"action",action,"source",sourceRef==null?"SYSTEM":sourceRef,"time",now()));
    }
}
