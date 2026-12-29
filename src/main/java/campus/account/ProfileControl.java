package campus.account;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.context.annotation.Lazy;
import campus.governance.GovernanceController;
import static campus.common.Support.*;

@Service
class ProfileControl {
    private final AccountMapper mapper;
    private final GovernanceController governance;
    ProfileControl(AccountMapper m,@Lazy GovernanceController g){mapper=m;governance=g;}
    Map<String,Object> publicProfile(String id){
        UserProfile p=mapper.profile(id);
        require(p!=null,"NOT_FOUND","资料不存在");
        return view(p);
    }
    Map<String,Map<String,Object>> publicProfiles(Collection<String> ids){
        Map<String,Map<String,Object>> result = new HashMap<>();
        if(ids.isEmpty()) return result;
        var scores = governance.creditSummaries(ids);
        for(UserProfile p : mapper.profiles(ids)){
            var credit = scores.get(p.userId());
            require(credit!=null,"NOT_FOUND","信用记录不存在");
            var entry = map("userId",p.userId(),"nickname",p.nickname(),"campus",p.campus());
            entry.putAll(credit);
            result.put(p.userId(),entry);
        }
        require(result.keySet().containsAll(ids),"NOT_FOUND","资料不存在");
        return result;
    }
    private Map<String,Object> view(UserProfile p){
        var result=map("userId",p.userId(),"nickname",p.nickname(),"campus",p.campus());
        result.putAll(governance.creditSummary(p.userId()));
        return result;
    }
    Map<String,Object> previewOwn(ProfileDraft draft){draft.checkOwner();return view(mapper.profile(actor()).preview(draft));}
    @Transactional
    public Map<String,Object> saveOwn(ProfileDraft draft){
        draft.checkOwner();
        UserProfile current=mapper.one("lock",actor());
        UserProfile p=current.update(draft);
        int duplicates=mapper.one("duplicate",p);
        mapper.saveProfile(p);
        var v=previewOwn(draft);
        v.put("saved",true);v.put("duplicate",duplicates>0);
        return v;
    }
}
