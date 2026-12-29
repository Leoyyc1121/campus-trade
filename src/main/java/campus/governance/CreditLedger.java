package campus.governance;

import java.time.Instant;
import java.util.*;
import campus.common.*;
import static campus.common.Support.*;

record ReviewCommand(String orderId,Integer rating,String body,String revieweeId){}
record Review(String reviewId,String orderId,String reviewerId,String revieweeId,int rating,String body){
    static Review submit(ReviewCommand cmd,String other){
        field(cmd.rating()!=null&&cmd.rating()>=1&&cmd.rating()<=5,"rating","请选择 1 至 5 星");
        field(cmd.body()==null||cmd.body().length()<=500,"body","评语最多 500 字");
        checkPublicText(cmd.body(),"body");
        require(cmd.revieweeId()==null||cmd.revieweeId().equals(other),"FORBIDDEN","只能评价交易对方");
        return new Review(id("V"),cmd.orderId(),actor(),other,cmd.rating(),cmd.body());
    }
    static void withdraw(Resolution decision,GovernanceMapper mapper,String reviewId){
        require("REVOKE".equals(decision.decision())&&mapper.write("withdraw",reviewId)==1,"CONFLICT","评价已撤销");
    }
}
record CreditEvent(String eventId,String userId,String sourceType,String sourceId,int delta,String reversalOf,Instant occurredAt){
    static CreditEvent post(String user,String type,String source,int delta,String original){
        return new CreditEvent(id("E"),user,type,source,delta,original,now());
    }
}
record Rules(int positive,int negative,int violation,int cancelHours,int pairDays,int cancelCount,int pairCount){
    static Rules read(GovernanceMapper db,String order,Instant time){
        Map<String,Object> row=db.one("rules",map("orderId",order,"time",time));
        require(row!=null,"UNAVAILABLE","未找到对应规则版本");
        return new Rules(number(row,"positive"),number(row,"negative"),number(row,"violation"),
          number(row,"cancelHours"),number(row,"pairDays"),number(row,"cancelCount"),number(row,"pairCount"));
    }
    private static int number(Map<String,Object> data,String key){return Integer.parseInt(data.get(key).toString());}
}

/** 记账只追加。撤评引用原始增量，即使规则更换或显示分封顶也能精确冲销。 */
record CreditLedger(String userId,int rawScore){
    static int initialize(GovernanceMapper db,String user){return db.write("init",user);}
    static CreditEvent applyReview(Review r,Rules rules){
        int delta=r.rating()>=4?rules.positive():r.rating()==3?0:rules.negative();
        return CreditEvent.post(r.revieweeId(),"REVIEW",r.reviewId(),delta,null);
    }
    static CreditEvent applyResolution(Resolution d,Rules rules){
        return CreditEvent.post(d.liableUserId(),"VIOLATION",d.caseId(),rules.violation(),null);
    }
    static CreditEvent reverse(CreditEvent e){
        return CreditEvent.post(e.userId(),"REVERSAL",e.sourceId(),-e.delta(),e.eventId());
    }
    int displayScore(){return Math.max(0,Math.min(100,rawScore));}
}
