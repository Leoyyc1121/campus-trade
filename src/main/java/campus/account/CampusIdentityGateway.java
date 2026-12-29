package campus.account;
import campus.common.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import static campus.common.Support.*;

@Component
class CampusIdentityGateway {
    private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final ObjectMapper mapper;
    @Value("${campus.identity-url}") String endpoint;
    @Value("${campus.service-key}") String serviceKey;
    CampusIdentityGateway(ObjectMapper mapper){this.mapper=mapper;}
    IdentityReply verify(LoginRequest req){
        try{
            HttpRequest http=HttpRequest.newBuilder(URI.create(endpoint+"/mock/v1/identities/verify"))
                .header("X-Service-Key",serviceKey).header("Content-Type","application/json")
                .timeout(Duration.ofSeconds(4))
                .POST(HttpRequest.BodyPublishers.ofString(json(map("requestId",requestId(),"account",req.account(),"credential",req.credential())))).build();
            var result=client.send(http,HttpResponse.BodyHandlers.ofString());
            if(result.statusCode()==200){
                var r=mapper.readValue(result.body(),IdentityReply.class);
                if(requestId().equals(r.requestId())&&r.verifiedAt()!=null&&(!r.eligible()||
                    (r.subjectId()!=null&&!r.subjectId().isBlank()&&r.subjectId().length()<=96))) return r;
            }
        }catch(InterruptedException e){Thread.currentThread().interrupt();}
        catch(java.io.IOException e){/* 无法核验时只开放公开浏览 */}
        throw new BizException("UNAVAILABLE","校园核验暂不可用，仍可浏览公开商品");
    }
}
