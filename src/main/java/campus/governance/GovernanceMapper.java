package campus.governance;

import java.util.*;
import java.time.Instant;
import campus.common.DbExecutor;
import org.springframework.stereotype.Repository;
import static campus.common.Support.*;

interface GovernanceMapper {
    <T> T one(String key,Object param);
    List<Map<String,Object>> list(String key,Object param);
    int write(String key,Object param);
    DisputeCase lockCase(String id);
    int appendEvent(CreditEvent e);
    long countWindow(String subjectId,String ruleCode,Instant from,Instant to);
    List<Map<String,Object>> openAlerts(String actor);
    List<Map<String,Object>> listCases(String scope,String id);
    int saveReview(Review review);
    int saveCase(DisputeCase item);
    int saveLock(DisputeLock lock);
}
@Repository
class GovernanceMapperImpl implements GovernanceMapper {
    private final DbExecutor db;
    GovernanceMapperImpl(DbExecutor db){this.db=db;}
    public <T> T one(String key,Object param){return db.selectOne("Governance."+key,param);}
    public List<Map<String,Object>> list(String key,Object param){return db.selectList("Governance."+key,param);}
    public int write(String key,Object param){return db.update("Governance."+key,param);}
    public DisputeCase lockCase(String id){return one("lockCase",id);}
    public int appendEvent(CreditEvent e){return db.insert("Governance.event",e);}
    public long countWindow(String subjectId,String ruleCode,Instant from,Instant to){
        Number n=one("countWindow",map("subject",subjectId,"rule",ruleCode,"from",from,"to",to));
        return n.longValue();
    }
    public List<Map<String,Object>> openAlerts(String actor){return list("alerts",actor);}
    public List<Map<String,Object>> listCases(String scope,String id){return list("cases",map("scope",scope,"user",id));}
    public int saveReview(Review review){return db.insert("Governance.saveReview",review);}
    public int saveCase(DisputeCase item){return db.insert("Governance.saveCase",item);}
    public int saveLock(DisputeLock lock){return db.insert("Governance.saveLock",lock);}
}
