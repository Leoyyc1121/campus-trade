package campus.governance;
import campus.trade.TradeController;
import java.util.*;
import java.time.*;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import static campus.common.Support.*;

@Service
class StatisticsControl {
    private final TradeController orders;
    StatisticsControl(@Lazy TradeController orders){this.orders=orders;}
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> run(String scope,LocalDate from,LocalDate to,String categoryId){
        String user=actor();
        field(Set.of("buy","sell","school").contains(scope),"scope","请选择统计范围");
        require(!scope.equals("school")||admin(),"FORBIDDEN","无权查全校统计");
        require(categoryId==null||scope.equals("school"),"FORBIDDEN","仅全校汇总可按分类筛选");
        field(!to.isBefore(from)&&from.getYear()>=1000&&to.getYear()<9999,"to","日期范围无效");
        var q=map("scope",scope,"userId",user,"fromTime",normalizeInterval(from),"toTime",normalizeInterval(to.plusDays(1)),"categoryId",categoryId);
        var result=new LinkedHashMap<>(orders.aggregate(q));
        result.put("scope",scope);result.put("start",from);result.put("endExclusive",to.plusDays(1));
        return result;
    }
    private Instant normalizeInterval(LocalDate d){return d.atStartOfDay().toInstant(ZoneOffset.ofHours(8));}
}
