package campus.common;

import java.nio.file.*;
import java.util.*;
import java.net.URI;
import java.net.InetSocketAddress;
import java.net.Socket;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ApplicationArguments;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class Health implements ApplicationRunner {
    private static final Logger log=LoggerFactory.getLogger(Health.class);
    private final DbExecutor db;
    @Value("${campus.image-dir}") String images;
    @Value("${campus.identity-url}") String identity;
    @Value("${campus.payment-url}") String payment;
    private final List<Long> search=new ArrayList<>(), detail=new ArrayList<>();
    public Health(DbExecutor db){this.db=db;}
    public void run(ApplicationArguments args)throws Exception{
        verifySchema();
        Files.createDirectories(Path.of(images));
        if(!Files.isWritable(Path.of(images)))throw new IllegalStateException("图片目录不可写");
        if(!status().containsKey("rules")||status().get("rules")==null)throw new IllegalStateException("缺少生效规则版本");
        for(String url:List.of(identity,payment)){
            URI u=URI.create(url);
            try(Socket s=new Socket()){s.connect(new InetSocketAddress(u.getHost(),u.getPort()),1000);}
            catch(Exception e){log.warn("外部接口暂不可用 {}",u.getHost()+":"+u.getPort());}
        }
    }
    // Verify physical layout separately from the effective business rule version.
    private void verifySchema() throws java.io.IOException {
        var manifest = new org.springframework.core.io.ClassPathResource("schema-v4.2.tsv");
        try (var input = manifest.getInputStream();
             var reader = new java.io.BufferedReader(new java.io.InputStreamReader(input,java.nio.charset.StandardCharsets.UTF_8))) {
            Set<String> expected = new HashSet<>(reader.lines().toList());
            Set<String> actual = new HashSet<>(db.<String>selectList("Common.schemaLayout",null));
            if (!actual.equals(expected)) throw new IllegalStateException("数据库表结构与 V4.2 的字段清单不符，请核对所选库和版本");
        }
    }
    public synchronized void sample(String path,long nanos){
        if(path.equals("/api/v1/products"))search.add(nanos);
        if(path.matches("/api/v1/orders/[^/]+"))detail.add(nanos);
    }
    private Map<String,Object> status(){return db.selectOne("Common.health",null);}
    private synchronized long p95(List<Long> values){
        if(values.isEmpty())return -1;
        values.sort(Long::compare);
        long ms=values.get((int)Math.ceil(.95*values.size())-1)/1000000;
        values.clear();return ms;
    }
    @Scheduled(initialDelay=60000,fixedDelay=60000)
    void report(){log.info("近一分钟检索 P95={} ms，详情 P95={} ms，未采样为 -1。恢复队列 {}",p95(search),p95(detail),status());}
}
