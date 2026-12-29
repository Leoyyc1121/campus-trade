package campus.governance;

import java.util.*;
import java.time.*;
import campus.common.*;
import org.springframework.web.bind.annotation.*;
import static campus.common.Support.*;

@RestController
@RequestMapping("/api/v1")
public class GovernanceController {
    private final ReviewControl reviews;
    private final DisputeControl cases;
    private final StatisticsControl statistics;
    private final GovernanceMapper mapper;
    private final Audit audit;

    public GovernanceController(ReviewControl reviews,DisputeControl cases,StatisticsControl statistics,GovernanceMapper mapper,Audit audit){
        this.reviews=reviews;this.cases=cases;this.statistics=statistics;this.mapper=mapper;this.audit=audit;
    }
    public record ReviewInput(Integer rating,String body,String revieweeId){}
    @PostMapping("/orders/{id}/reviews")
    public ApiResult submitReview(@PathVariable String id,@RequestBody ReviewInput input){
        return ApiResult.ok(reviews.submit(new ReviewCommand(id,input.rating(),input.body(),input.revieweeId())));
    }
    @GetMapping("/users/{id}/credit")
    public ApiResult credit(@PathVariable String id){
        var v=creditSummary(id);
        if(viewer()!=null)v.put("reviews",mapper.list("reviews",id));
        return ApiResult.ok(v);
    }
    @PostMapping("/cases")
    public ApiResult file(@RequestBody ReportCommand cmd){return ApiResult.ok(cases.file(cmd));}
    @GetMapping("/cases/{id}")
    public ApiResult caseDetail(@PathVariable String id){actor();return ApiResult.ok(cases.detail(id));}
    @PostMapping("/cases/{id}/evidence")
    public ApiResult evidence(@PathVariable String id,@RequestBody EvidenceInput input){
        return ApiResult.ok(cases.supplement(id,input));
    }
    @PutMapping("/cases/{id}/handler")
    public ApiResult assign(@PathVariable String id,@RequestBody Map<String,String> input){
        cases.assign(id,input.get("handlerId"),input.get("reason"));return ApiResult.ok(map("assigned",true));
    }
    @PostMapping("/cases/{id}/resolution")
    public ApiResult resolve(@PathVariable String id,@RequestBody DecisionCommand input){
        return ApiResult.ok(cases.resolve(id,input));
    }
    @PostMapping("/refunds/{id}/check")
    public ApiResult refundCheck(@PathVariable String id){return ApiResult.ok(cases.reconcileRefund(id,false));}
    @GetMapping("/admin/alerts")
    public ApiResult alerts(@RequestParam(defaultValue="") String rule){return ApiResult.ok(cases.alerts(rule));}
    @PostMapping("/admin/alerts/{id}/actions")
    public ApiResult handleAlert(@PathVariable String id,@RequestBody Map<String,String> input){
        return ApiResult.ok(cases.reviewAlert(id,input.get("action"),input.get("reason")));
    }
    @GetMapping("/statistics")
    public ApiResult statistics(@RequestParam String scope,@RequestParam LocalDate from,@RequestParam LocalDate to,
                                @RequestParam(required=false)String categoryId){
        return ApiResult.ok(statistics.run(scope,from,to,categoryId));
    }
    @GetMapping("/cases")
    public ApiResult listCases(@RequestParam(defaultValue="mine") String scope){
        actor();return ApiResult.ok(cases.listCases(scope));
    }
    public void initCredit(String userId){
        if(CreditLedger.initialize(mapper,userId)>0)audit.log("CREDIT",userId,"OPEN",requestId());
    }
    public Map<String,Object> creditSummary(String id){return reviews.summary(id);}
    public Map<String,Map<String,Object>> creditSummaries(Collection<String> userIds){return reviews.summaries(userIds);}
    public boolean isLocked(String orderId){return mapper.<Integer>one("locked",orderId)>0;}
    public void checkRisk(TradeEvent event){cases.checkRisk(event);}
}
