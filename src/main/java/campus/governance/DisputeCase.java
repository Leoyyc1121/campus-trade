package campus.governance;
import java.time.*;
import java.util.*;
import static campus.common.Support.*;

record ReportCommand(String type,String targetRef,String reason,List<String> refs,String requestKey){}
record DecisionCommand(String decision,String reason,String liableUserId){}
record EvidenceInput(String statement,List<String> refs){}
record Report(String reportId,String caseId,String reporterId,String respondentId,String targetRef,String requestKey,String reason){
    static Report submit(ReportCommand cmd,String caseId,String other){
        return new Report(id("R"),caseId,actor(),other,cmd.type()+":"+cmd.targetRef(),requestId(),cmd.reason());
    }
    void amendEvidence(Evidence e){require(e.caseId().equals(caseId),"FORBIDDEN","材料不属于本案");}
}
record Evidence(String evidenceId,String caseId,String submitterId,String sourceType,String sourceRef,String snapshot,String accessScope){
    static Evidence capture(String cid,String type,String ref,String content){
        return new Evidence(id("X"),cid,actor(),type,ref,json(map("content",content)),"PARTIES");
    }
    static boolean validateAccess(String user,Set<String> parties,String handler){
        return parties.contains(user)||user.equals(handler);
    }
}
record DisputeLock(String caseId,String orderId,boolean active){
    static DisputeLock acquire(String cid,String order){return new DisputeLock(cid,order,true);}
    void release(GovernanceMapper mapper){if(isActive())mapper.write("release",caseId);}
    boolean isActive(){return active;}
}
record Resolution(String resolutionId,String caseId,String handlerId,String decision,String reason,String liableUserId,Instant recordedAt,Instant appliedAt){
    static Resolution record(String caseId,DecisionCommand cmd){
        return new Resolution(id("D"),caseId,actor(),cmd.decision(),text(cmd.reason(),"reason",2000),cmd.liableUserId(),now(),null);
    }
    Resolution markApplied(Instant time){return new Resolution(resolutionId,caseId,handlerId,decision,reason,liableUserId,recordedAt,time);}
}
record DisputeCase(String caseId,String caseType,String targetType,String targetId,String orderId,String handlerId,
                   String status,Instant acceptedAt,Instant closedAt){
    static DisputeCase accept(String type,String ref,String order){
        return new DisputeCase(id("C"),type,type,ref,order,null,"PENDING",now(),null);
    }
    void assign(String handler){require(closedAt==null&&handler!=null,"CONFLICT","案件不可分派");}
    void recuse(String next){assign(next);require(!next.equals(handlerId),"CONFLICT","请选择其他承办人");}
    void addEvidence(Evidence e){require(closedAt==null&&caseId.equals(e.caseId()),"CONFLICT","本案已关闭");}
    void waitForRefund(String ref){require("PROCESSING".equals(status)&&ref!=null,"CONFLICT","退款未登记");}
    void close(Resolution d){require(caseId.equals(d.caseId())&&d.appliedAt()!=null,"CONFLICT","处置尚未完成");}
}
record RiskAlert(String alertId,String ruleCode,String subjectId,Instant windowStart,Instant windowEnd,String caseId,String status,String reason){
    static RiskAlert raise(String rule,String subject,Instant from,Instant to){
        return new RiskAlert(id("L"),rule,subject,from,to,null,"OPEN",null);
    }
    RiskAlert linkCase(String ref,String why){return new RiskAlert(alertId,ruleCode,subjectId,windowStart,windowEnd,ref,"TRANSFERRED",why);}
    RiskAlert dismiss(String why){return new RiskAlert(alertId,ruleCode,subjectId,windowStart,windowEnd,null,"CLOSED",text(why,"reason",2000));}
}
