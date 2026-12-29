import com.sun.net.httpserver.*;
import javax.net.ssl.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.regex.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** 演示身份目录只从回环地址接收平台的凭据核验，不授予平台角色。 */
public class CampusIdentityService {
    private static final String service=Objects.requireNonNull(System.getenv("CAMPUS_SERVICE_KEY"));
    private static final String password=Objects.requireNonNull(System.getenv("CAMPUS_DEMO_PASSWORD"));
    private static final Pattern item=Pattern.compile("\"(account|credential|requestId)\"\\s*:\\s*\"([a-zA-Z0-9_.:-]{1,128})\"");
    public static void main(String[] args)throws Exception {
        KeyStore store=KeyStore.getInstance("PKCS12");
        char[] pass=System.getenv("CAMPUS_STORE_PASSWORD").toCharArray();
        try(var stream=Files.newInputStream(Path.of(System.getenv("CAMPUS_KEYSTORE")))){store.load(stream,pass);}
        var km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(store,pass);
        var ctx=SSLContext.getInstance("TLS");ctx.init(km.getKeyManagers(),null,null);
        var server=HttpsServer.create(new InetSocketAddress("127.0.0.1",Integer.parseInt(System.getenv().getOrDefault("CAMPUS_IDENTITY_PORT","9444"))),32);
        server.setHttpsConfigurator(new HttpsConfigurator(ctx));
        server.createContext("/mock/v1/identities/verify",CampusIdentityService::verify);
        server.setExecutor(Executors.newFixedThreadPool(6));server.start();
    }
    private static void verify(HttpExchange http)throws IOException{
        try(http){
            if(!"POST".equals(http.getRequestMethod())||!service.equals(http.getRequestHeaders().getFirst("X-Service-Key"))){
                http.sendResponseHeaders(403,-1);return;
            }
            String input=new String(http.getRequestBody().readNBytes(4096),UTF_8);
            Map<String,String> values=new HashMap<>();
            Matcher m=item.matcher(input);while(m.find())values.put(m.group(1),m.group(2));
            String name=values.getOrDefault("account","");
            boolean eligible=MessageDigest.isEqual(password.getBytes(UTF_8),values.getOrDefault("credential","").getBytes(UTF_8))
                && name.matches("demo(10[1-9]|1[1-3][0-9]|140|90[12])");
            String json="{\"requestId\":\""+values.getOrDefault("requestId","")+"\",\"subjectId\":"+
              (eligible?"\"S"+name.substring(4)+"\"":"null")+",\"eligible\":"+eligible+",\"verifiedAt\":\""+
              Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS)+"\"}";
            byte[] response=json.getBytes(UTF_8);
            http.getResponseHeaders().set("Content-Type","application/json; charset=utf-8");
            http.sendResponseHeaders(200,response.length);http.getResponseBody().write(response);
        }
    }
}
