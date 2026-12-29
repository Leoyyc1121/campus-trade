package campus.governance;

import java.util.*;
import campus.common.*;
import campus.account.AccountController;
import campus.trade.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.context.annotation.Lazy;
import static campus.common.Support.*;

@Service
class ReviewControl {
    private final GovernanceMapper mapper;
    private final TradeController orders;
    private final AccountController accounts;
    private final Audit audit;
    ReviewControl(GovernanceMapper m,@Lazy TradeController t,@Lazy AccountController a,Audit audit){
        mapper=m;orders=t;accounts=a;this.audit=audit;
    }
    Map<String,Object> summary(String user){
        Map<String,Object> v=mapper.one("credit",user);
        require(v!=null,"NOT_FOUND","信用记录不存在");
        return creditView(user,v);
    }
    Map<String,Map<String,Object>> summaries(Collection<String> users){
        var result=new LinkedHashMap<String,Map<String,Object>>();
        if(users.isEmpty())return result;
        for(var v:mapper.list("creditBatch",map("ids",new LinkedHashSet<>(users)))){
            String id=(String)v.get("userId");
            result.put(id,creditView(id,v));
        }
        return result;
    }
    private Map<String,Object> creditView(String user,Map<String,Object> v){
        int n=((Number)v.get("reviewCount")).intValue();
        var ledger=new CreditLedger(user,((Number)v.get("rawScore")).intValue());
        return map("score",ledger.displayScore(),"count",n,"mean",v.get("mean"),"smallSample",n>0&&n<3);
    }
    boolean evaluateEligibility(Order o){
        return o.status==OrderState.COMPLETED&&(actor().equals(o.buyerId)||actor().equals(o.sellerId));
    }
    @Transactional
    public Map<String,Object> submit(ReviewCommand cmd){
        Order o=orders.lockOrder(cmd.orderId());
        require(o!=null&&evaluateEligibility(o),"FORBIDDEN","仅限已完成订单的交易双方");
        var r=Review.submit(cmd,actor().equals(o.sellerId)?o.buyerId:o.sellerId);
        Map<String,Object> prior=mapper.one("prior",map("orderId",o.orderId,"actor",actor()));
        if(prior!=null)return prior;
        mapper.saveReview(r);
        var e=CreditLedger.applyReview(r,Rules.read(mapper,o.orderId,now()));
        post(e);
        accounts.emit(new TradeEvent(r.reviewId(),r.revieweeId(),"REVIEW",o.orderId));
        return map("reviewId",r.reviewId(),"delta",e.delta());
    }
    void post(CreditEvent e){
        mapper.one("ledger",e.userId());
        mapper.appendEvent(e);
        audit.log("CREDIT",e.userId(),e.sourceType(),e.sourceId());
    }
}
