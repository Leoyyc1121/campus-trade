package campus.governance;

import campus.common.*;
import campus.market.*;
import campus.trade.*;
import campus.account.AccountController;
import java.util.*;
import java.time.*;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.slf4j.LoggerFactory;
import static campus.common.Support.*;

@Service
class DisputeControl {
    private final TradeController orders;
    private final MarketController market;
    private final AccountController accounts;
    private final ReviewControl reviews;
    private final GovernanceMapper db;
    private final TransactionTemplate tx;
    private final Audit audit;
    private final Pages pages;

    DisputeControl(@Lazy TradeController t,@Lazy MarketController m,@Lazy AccountController a,
                   ReviewControl reviews,GovernanceMapper db,TransactionTemplate tx,Audit audit,Pages pages){
        orders=t;market=m;accounts=a;this.reviews=reviews;this.db=db;this.tx=tx;this.audit=audit;this.pages=pages;
    }
    private void notify(String id,String user,String cid){
        accounts.emit(new TradeEvent(id,user,"CASE",cid));
    }
    private static void permitted(boolean ok){require(ok,"FORBIDDEN","无本案操作权限");}
    private DisputeCase find(String cid,boolean lock){
        DisputeCase c=lock?db.lockCase(cid):db.one("getCase",cid);
        permitted(c!=null);
        return c;
    }
    private Set<String> parties(DisputeCase item){
        Set<String> ids=new LinkedHashSet<>();
        for(var row:db.list("parties",item.caseId())){
            ids.add((String)row.get("reporterId"));ids.add((String)row.get("respondentId"));
        }
        if(item.caseType().equals("RISK")){
            String subjects=db.one("subjects",item.caseId());
            if(subjects!=null)ids.addAll(Arrays.asList(subjects.split(":")));
        }
        return ids;
    }
    // 举报人和被举报人可以答辩；关联交易的双方均须回避，即使未直接参与举报。
    private Set<String> conflicts(DisputeCase item){
        var excluded=parties(item);
        if(item.orderId()!=null){
            Map<String,Object> order=db.one("riskOrder",item.orderId());
            require(order!=null,"CONFLICT","无法核对案件关联的交易");
            excluded.add((String)order.get("buyerId"));
            excluded.add((String)order.get("sellerId"));
        }
        return excluded;
    }
    private boolean handles(DisputeCase c){return admin()&&actor().equals(c.handlerId())&&!conflicts(c).contains(actor());}
    private Map<String,Object> replay(ReportCommand cmd){
        Map<String,Object> old=db.one("replay",map("actor",actor(),"key",requestId()));
        if(old==null)return null;
        require(Objects.equals(old.get("reason"),cmd.reason())&&Objects.equals(old.get("targetRef"),cmd.type()+":"+cmd.targetRef()),
            "REPLAY_CONFLICT","同一申请号不能改变事由或对象");
        return map("caseId",old.get("caseId"),"locked","TRADE".equals(cmd.type()),"replayed",true);
    }

    @Transactional
    public Map<String,Object> file(ReportCommand cmd){
        String user=actor(),ref=text(cmd.targetRef(),"targetRef",32), type=text(cmd.type(),"type",24);
        text(cmd.reason(),"reason",2000);
        Map<String,Object> old=replay(cmd);
        if(old!=null)return old;
        String other,orderId=null,summary=null;
        boolean trade=type.equals("TRADE");
        // 先锁目标再找未结案。相同目标的两个首次申请不能各自占用履约权。
        switch(type){
            case "TRADE" -> {
                Order order=orders.lockOrder(ref);
                permitted(order!=null&&(user.equals(order.buyerId)||user.equals(order.sellerId)));
                require(order.status==OrderState.PENDING_DELIVERY,"CONFLICT","只能对待交付订单提出纠纷");
                other=user.equals(order.buyerId)?order.sellerId:order.buyerId;orderId=ref;
            }
            case "PRODUCT" -> other=db.one("product",ref);
            case "REVIEW" -> {
                Map<String,Object> row=db.one("review",ref);
                require(row!=null&&"ACTIVE".equals(row.get("status")),"CONFLICT","评价已失效");
                other=(String)row.get("reviewerId");orderId=(String)row.get("orderId");
                summary=row.get("rating")+" 星 · "+Objects.toString(row.get("body"),"无文字评价");
            }
            case "USER" -> other=db.one("account",ref);
            default -> throw new BizException("INVALID_FIELD","请选择举报对象","type");
        }
        permitted(other!=null&&!user.equals(other));
        old=replay(cmd);if(old!=null)return old;
        DisputeCase item=db.one("pending",map("type",type,"ref",ref));
        if(item==null){
            item=DisputeCase.accept(type,ref,orderId);
            db.saveCase(item);
            // 完整保留受理时可以核实的举报对象，和申请人自行选择的附件分别计数。
            if(type.equals("PRODUCT"))summary=market.evidence(user,ref);
            if(summary!=null)db.write("evidence",new Evidence(id("X"),item.caseId(),user,
                    "TARGET",ref,json(map("content",summary)),"HANDLER"));
            if(trade)db.saveLock(DisputeLock.acquire(item.caseId(),orderId));
        }
        String cid=item.caseId();
        Report report=Report.submit(cmd,cid,other);
        db.write("report",report);
        if(item.handlerId()!=null&&conflicts(item).contains(item.handlerId())){
            db.write("unassign",cid);
            audit.log("CASE",cid,"RECUSE",report.reportId());
        }
        Map<String,Object> response=attachments(item,cmd.refs());
        response.put("caseId",cid);response.put("locked",trade);
        notify(report.reportId(),other,cid);
        audit.log("CASE",cid,"FILE",report.reportId());
        return response;
    }
    private Map<String,Object> attachments(DisputeCase c,List<String> refs){
        List<Integer> denied=new ArrayList<>();
        if(refs==null)refs=List.of();
        for(int i=0;i<refs.size();i++){
            String ref=refs.get(i);
            if(ref==null||ref.isBlank()||ref.length()>80||appendEvidence(c,ref)==null)denied.add(i);
        }
        return map("saved",refs.size()-denied.size(),"denied",denied.size(),"deniedIndexes",denied);
    }
    private Evidence appendEvidence(DisputeCase c,String ref){
        String content=market.evidence(actor(),ref);
        if(content==null)return null;
        String kind=ref.startsWith("I")?"IMAGE":ref.startsWith("P")?"PRODUCT":"MESSAGE";
        Evidence e=Evidence.capture(c.caseId(),kind,ref,content);
        c.addEvidence(e);
        db.write("evidence",e);
        return e;
    }
    @Transactional
    public Map<String,Object> supplement(String id,EvidenceInput input){
        DisputeCase item=find(id,true);
        Set<String> people=parties(item);
        permitted(Evidence.validateAccess(actor(),people,handles(item)?item.handlerId():null));
        require(item.closedAt()==null&&db.one("decision",id)==null,"CONFLICT","已作出决定，不再追加材料");
        boolean statement=input.statement()!=null&&!input.statement().isBlank();
        boolean files=input.refs()!=null&&!input.refs().isEmpty();
        field(statement||files,"statement","请填写说明或选择材料");
        if(handles(item))permitted(statement&&!files);
        if(statement){
            Evidence e=Evidence.capture(id,"STATEMENT",requestId(),text(input.statement(),"statement",3000));
            item.addEvidence(e);db.write("evidence",e);
        }
        var result=attachments(item,input.refs());
        if(item.handlerId()!=null)people.add(item.handlerId());
        String event=id("N");
        for(String u:people)if(!u.equals(actor()))notify(event,u,id);
        audit.log("CASE",id,"EVIDENCE",requestId());
        return result;
    }
    Map<String,Object> listCases(String scope){
        field(Set.of("mine","assigned","pending").contains(scope),"scope","无效范围");
        if(!scope.equals("mine"))permitted(admin());
        var page=pages.page(scope,db.listCases(scope,actor()),v->(String)v.get("caseId"));
        if(admin())page.put("handlers",db.list("handlers",null));
        return page;
    }
    @Transactional(readOnly=true)
    public Map<String,Object> detail(String id){
        DisputeCase item=find(id,false);
        Set<String> people=parties(item);
        boolean handler=handles(item),participant=people.contains(actor());
        permitted(handler||participant||admin());
        var v=map("caseId",id,"type",item.caseType(),"targetRef",item.targetId(),"createdAt",item.acceptedAt(),
                  "handlerId",item.handlerId(),"status",item.status(),"canReply",false,"closedAt",item.closedAt());
        v.put("isParty",participant);
        v.put("isHandler",handler);
        if(admin()){
            Set<String> ineligible=conflicts(item);
            v.put("handlers",db.list("handlers",null).stream().filter(h->!ineligible.contains(h.get("userId"))).toList());
        }
        if(!handler&&!participant)return v; // 分派员只见必要索引，不能读取案件材料
        var reports=db.list("parties",id);
        var allowed=reports.stream().filter(r->handler||actor().equals(r.get("reporterId"))||actor().equals(r.get("respondentId"))).toList();
        if(!allowed.isEmpty())v.putAll(allowed.get(0));
        v.put("reports",allowed);
        if(handler){
            v.put("parties",people);
            if(Set.of("PRODUCT","REVIEW").contains(item.caseType()))
                v.put("targetSummary",db.one("targetSummary",id));
        }
        Resolution d=db.one("decision",id);
        v.put("canReply",participant&&d==null);
        v.put("decision",d==null?null:d.decision());
        v.put("decisionReason",d==null?null:d.reason());
        v.put("refundId",db.one("refundId",id));
        if(handler&&item.orderId()!=null)v.put("snapshot",orders.caseSnapshot(item.orderId()));
        if(item.caseType().equals("RISK"))v.put("reason",db.one("alertReason",id));
        v.put("evidence",db.list("materials",id).stream().filter(row->handler||actor().equals(row.get("submitterId"))
            ||item.handlerId()!=null&&item.handlerId().equals(row.get("submitterId"))
            ||allowed.stream().anyMatch(r->r.get("reporterId").equals(row.get("submitterId"))||r.get("respondentId").equals(row.get("submitterId")))).toList());
        return v;
    }
    @Transactional
    public void assign(String id,String next,String reason){
        permitted(admin());
        var c=find(id,true);
        field(next!=null,"handlerId","请选择承办人");
        permitted(!conflicts(c).contains(next)&&db.list("handlers",null).stream().anyMatch(h->next.equals(h.get("userId"))));
        require(c.closedAt()==null,"CONFLICT","案件已结案");
        if(next.equals(c.handlerId()))return;
        if(c.handlerId()==null)c.assign(next);
        else {
            c.recuse(next);
            // 保留旧客户端只传 handlerId 的约定。手工回避的说明仅供内部审计。
            String why=reason==null?"承办人调整":text(reason,"reason",500);
            Evidence trace=new Evidence(id("X"),id,actor(),"REASSIGN",c.handlerId(),
                    json(map("from",c.handlerId(),"to",next,"reason",why)),"AUDIT");
            db.write("evidence",trace);
            audit.log("CASE",id,"REASSIGN",trace.evidenceId());
        }
        db.write("assign",map("caseId",id,"handlerId",next));
        audit.log("CASE",id,"ASSIGN",next);
        notify(id("N"),next,id);
    }
    @Transactional
    public Map<String,Object> resolve(String cid,DecisionCommand cmd){
        var before=find(cid,false);
        permitted(handles(before));
        if(before.orderId()!=null)orders.lockOrder(before.orderId());
        if("PRODUCT".equals(before.caseType()))db.one("product",before.targetId());
        if("REVIEW".equals(before.caseType()))db.one("review",before.targetId());
        DisputeCase c=find(cid,true);
        permitted(handles(c));
        Resolution prior=db.one("decision",cid);
        if(prior!=null)return outcome(prior);
        field(cmd.decision()!=null,"decision","请选择处置");
        var d=Resolution.record(cid,cmd);
        if(d.liableUserId()!=null)permitted(!d.decision().equals("DISMISS")&&parties(c).contains(d.liableUserId()));
        String expected=switch(d.decision()){
            case "DISMISS"->c.caseType();
            case "CONTINUE","CANCEL_REFUND"->"TRADE";
            case "HIDE"->"PRODUCT";
            case "REVOKE"->"REVIEW";
            case "VIOLATION"->c.caseType().matches("USER|RISK")&&d.liableUserId()!=null?c.caseType():"";
            default->"";
        };
        field(expected.equals(c.caseType()),"decision","本类案件不适用此决定");
        db.write("decide",d);
        audit.log("CASE",cid,"DECIDE",d.resolutionId());
        switch(d.decision()){
            case "CANCEL_REFUND" -> {
                var refund=orders.requestCancellation(c.orderId(),cid);
                c.waitForRefund(refund.refundId);
                for(String user:parties(c))notify(refund.refundId,user,cid);
                return outcome(d);
            }
            case "HIDE" -> market.restrict(new VisibilityCommand(c.targetId(),"RESTRICT",d.reason(),cid));
            case "REVOKE" -> {
                Review.withdraw(d,db,c.targetId());
                reviews.post(CreditLedger.reverse(db.one("original",c.targetId())));
            }
        }
        return outcome(close(c,d));
    }
    private Map<String,Object> outcome(Resolution d){
        boolean closed=d.appliedAt()!=null;
        var v=map("caseId",d.caseId(),"decision",d.decision(),"closed",closed);
        if("CANCEL_REFUND".equals(d.decision())){
            v.put("refundId",db.one("refundId",d.caseId()));
            v.put("orderStatus",closed?"CANCELLED":"CANCELLING");
        }
        return v;
    }
    private Resolution close(DisputeCase c,Resolution d){
        if(d.liableUserId()!=null)reviews.post(CreditLedger.applyResolution(d,Rules.read(db,c.orderId(),c.acceptedAt())));
        Resolution done=d.markApplied(now());
        c.close(done);
        db.write("apply",done);
        db.write("close",done);
        if("TRADE".equals(c.caseType()))DisputeLock.acquire(c.caseId(),c.orderId()).release(db);
        for(String user:parties(c))notify(d.resolutionId(),user,c.caseId());
        audit.log("CASE",c.caseId(),"CLOSE",d.resolutionId());
        return done;
    }
    Map<String,Object> reconcileRefund(String ref,boolean background){
        DisputeCase c=db.one("refundCase",ref);
        permitted(c!=null&&(background||handles(c)));
        if(c.closedAt()!=null)return map("result","SUCCESS","orderStatus","CANCELLED","closed",true);
        Refund refund=orders.reconcileRefund(ref);
        if(refund.status!=RefundState.SUCCESS)return map("result",refund.status.name(),"orderStatus","CANCELLING","closed",false);
        tx.executeWithoutResult(s->applyCancellation(c,refund,background));
        return map("result","SUCCESS","orderStatus","CANCELLED","closed",true);
    }
    private void applyCancellation(DisputeCase item,Refund refund,boolean background){
        orders.lockOrder(item.orderId());
        var c=find(item.caseId(),true);
        permitted(background||handles(c));
        Resolution d=db.one("decision",c.caseId());
        if(d.appliedAt()!=null)return;
        require(d.resolutionId().equals(refund.resolutionId),"CONFLICT","退款与决定不符");
        orders.finishCancellation(c.orderId(),refund);
        close(c,d);
    }
    @Scheduled(fixedDelay=15000)
    public void recover(){
        for(var row:db.list("unfinished",null)){
            String ref=(String)row.get("refundId");
            try{reconcileRefund(ref,true);}
            catch(RuntimeException e){LoggerFactory.getLogger(DisputeControl.class).warn("裁决退款 {} 待重试 {}",ref,e.getClass().getSimpleName());}
        }
    }
    void checkRisk(TradeEvent event){
        boolean cancel="BUYER".equals(event.eventType());
        if(!cancel&&!"COMPLETED".equals(event.eventType()))return;
        String order=event.ref();
        Map<String,Object> ids=db.one("riskOrder",order);
        String buyer=(String)ids.get("buyerId"),seller=(String)ids.get("sellerId");
        String subject=cancel?buyer:String.join(":",new TreeSet<>(List.of(buyer,seller)));
        String rule=cancel?"CANCEL_24H":"PAIR_7D";
        Rules v=Rules.read(db,order,event.occurredAt());
        int threshold=cancel?v.cancelCount():v.pairCount();
        // 精度为秒。以本次事件所在秒的下一秒为开区间右端，当前交易也计入窗口。
        Instant end=event.occurredAt().plusSeconds(1);
        Instant start=end.minus(cancel?Duration.ofHours(v.cancelHours()):Duration.ofDays(v.pairDays()));
        db.one("ledger",subject.split(":")[0]);
        long count=db.countWindow(subject,rule,start,end);
        if(count>=threshold)db.write("raise",RiskAlert.raise(rule,subject,start,end));
    }
    Map<String,Object> alerts(String rule){
        permitted(admin());
        field(Set.of("","CANCEL_24H","PAIR_7D").contains(rule),"rule","请选择有效的告警规则");
        // 先按规则选出待核查记录，再形成与本次查询条件绑定的分页快照。
        var rows=db.openAlerts(actor()).stream().filter(r->rule.isEmpty()||rule.equals(r.get("rule"))).toList();
        var page=pages.page("alerts:"+rule,rows,row->(String)row.get("alertId"));
        for(Object v:(List<?>)page.get("items")){
            @SuppressWarnings("unchecked") var row=(Map<String,Object>)v;
            var entries=db.list("windowOrders",map("subject",row.get("subjectId"),"rule",row.get("rule"),
                "from",Instant.parse((String)row.get("windowStart")),"to",Instant.parse((String)row.get("windowEnd"))));
            row.put("orders",entries);row.put("count",entries.size());
        }
        return page;
    }
    @Transactional
    public Map<String,Object> reviewAlert(String ref,String action,String reason){
        permitted(admin());
        RiskAlert a=db.one("alert",ref);
        require(a!=null,"NOT_FOUND","告警不存在");
        permitted(!Arrays.asList(a.subjectId().split(":")).contains(actor()));
        if(!"OPEN".equals(a.status()))return map("caseId",a.caseId(),"closed",true);
        text(reason,"reason",2000);
        if("TRANSFER".equals(action)){
            var c=DisputeCase.accept("RISK",ref,null);
            db.saveCase(c);a=a.linkCase(c.caseId(),reason);
            for(String u:a.subjectId().split(":"))notify(ref,u,c.caseId());
        }else{
            field("DISMISS".equals(action),"action","请选择误报或转案");
            a=a.dismiss(reason);
        }
        db.write("handle",a);audit.log("ALERT",ref,action,requestId());
        return map("closed",true,"caseId",a.caseId());
    }
}
