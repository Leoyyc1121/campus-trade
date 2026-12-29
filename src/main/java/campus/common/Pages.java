package campus.common;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;
import java.time.Instant;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import static campus.common.Support.*;

@Component
public class Pages {
    private record Snapshot(String owner, List<String> keys, Instant until) {}
    private final Map<String,Snapshot> cache=new ConcurrentHashMap<>();

    @Scheduled(fixedDelay=60000)
    void expire(){cache.values().removeIf(s->!s.until.isAfter(now()));}

    /** 列表每次重查权限。游标只在原查询的编号序列上前移，避免新增记录挤动页边界。 */
    public <T> Map<String,Object> page(String scope,List<T> rows,Function<T,String> idFn){
        HttpServletRequest r=request();
        String owner=viewer()+"|"+r.getRequestURI()+"|"+scope;
        String q=r.getParameter("queryId"), cur=r.getParameter("cursor"), raw=r.getParameter("page");
        int page=number(raw,1), pos=number(cur,0);
        field(page>0 && pos>=0,"page","页码应从 1 开始");
        if(q==null||q.isBlank()){
            field(page==1&&pos==0,"page","请从第一页重新查询");
            q=id("Q");
            // 同时限制快照个数与 ID 总数，优先淘汰最早到期的查询。
            synchronized(cache){
                long total=cache.values().stream().mapToLong(x->x.keys().size()).sum();
                while(!cache.isEmpty()&&(cache.size()>=2048||total+rows.size()>2_000_000)){
                    var oldest=cache.entrySet().stream().min(java.util.Comparator.comparing(e->e.getValue().until()));
                    if(oldest.isEmpty())break;
                    Snapshot removed=cache.remove(oldest.get().getKey());
                    if(removed!=null)total-=removed.keys.size();
                }
            }
            cache.put(q,new Snapshot(owner,rows.stream().map(idFn).toList(),now().plusSeconds(600)));
        } else field(cur!=null,"cursor","请携带原查询游标");
        Snapshot snap=cache.get(q);
        require(snap!=null&&owner.equals(snap.owner)&&snap.until.isAfter(now()),"STALE_VERSION","查询已失效，请重新查询");
        field(pos<=snap.keys.size(),"cursor","游标无效");
        Map<String,T> visible=new HashMap<>();
        rows.forEach(t->visible.put(idFn.apply(t),t));
        List<T> items=new ArrayList<>();
        while(pos<snap.keys.size()&&items.size()<20){
            T row=visible.get(snap.keys.get(pos++));if(row!=null)items.add(row);
        }
        return map("queryId",q,"items",items,"nextCursor",pos<snap.keys.size()?String.valueOf(pos):null,"page",page);
    }
    private int number(String s,int fallback){
        if(s==null||s.isEmpty())return fallback;
        field(s.matches("[0-9]{1,8}"),"page","页码或游标无效");
        return Integer.parseInt(s);
    }
}
