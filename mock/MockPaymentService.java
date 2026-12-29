import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.regex.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.*;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * 独立的课程模拟支付服务。每笔付款或退款的最终结果先原子落盘，再返回给平台。
 * 使用单实例部署，服务端开关仅从本地文件读取。外部请求没有指定成功结果的权限。
 */
public class MockPaymentService {
    private static final Path ROOT = Path.of(System.getenv().getOrDefault("CAMPUS_PAYMENT_DIR","payment-data"));
    private static final String KEY = Objects.requireNonNull(System.getenv("CAMPUS_SERVICE_KEY"));
    private static final String CALLBACK = System.getenv().getOrDefault("CAMPUS_CALLBACK_URL",
            "https://localhost:8443/api/v1/callbacks/payments");
    private static final String PREFIX = "/mock/v1/";
    private static HttpClient client;
    private static final Pattern URL = Pattern.compile("/mock/v1/(payments|refunds)(?:/([a-zA-Z0-9_-]{1,32}))?");

    public static void main(String[] args) throws Exception {
        Files.createDirectories(ROOT);
        char[] password = Objects.requireNonNull(System.getenv("CAMPUS_STORE_PASSWORD")).toCharArray();
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (var stream = Files.newInputStream(Path.of(System.getenv("CAMPUS_KEYSTORE")))) {
            store.load(stream, password);
        }
        KeyManagerFactory km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(store,password);
        TrustManagerFactory tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tm.init(store);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(km.getKeyManagers(),tm.getTrustManagers(),null);
        client = HttpClient.newBuilder().sslContext(context).connectTimeout(Duration.ofSeconds(2)).build();
        var address = new InetSocketAddress("localhost",Integer.parseInt(
                System.getenv().getOrDefault("CAMPUS_PAYMENT_PORT","9443")));
        var server = HttpsServer.create(address,64);
        server.setHttpsConfigurator(new HttpsConfigurator(context));
        server.createContext(PREFIX, MockPaymentService::handle);
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.start();
        System.out.println("IF-02 / IF-03 ready on " + address + " | " + ROOT.toAbsolutePath());
    }

    private static void handle(HttpExchange ex) throws IOException {
        try (ex) {
            var supplied = ex.getRequestHeaders().getFirst("X-Service-Key");
            if (supplied == null || !MessageDigest.isEqual(KEY.getBytes(UTF_8),supplied.getBytes(UTF_8))) {
                respond(ex,403,"{}"); return;
            }
            var path = URL.matcher(ex.getRequestURI().getPath());
            boolean post = ex.getRequestMethod().equals("POST");
            if (!path.matches() || (!post && !ex.getRequestMethod().equals("GET"))
                    || post != (path.group(2) == null)) {
                respond(ex,404,"{}"); return;
            }
            boolean refund = path.group(1).equals("refunds");
            Result result;
            try {
                Map<String,String> input = post ? parse(ex.getRequestBody().readNBytes(2049)) : null;
                result = execute(refund,path.group(2),input);
            } catch (IllegalArgumentException bad) {
                result = new Result(422,"{}");
            } catch (Exception unavailable) {
                System.err.println("模拟交易存储或配置异常 " + unavailable.getClass().getSimpleName());
                result = new Result(503,"{}");
            }
            respond(ex,result.status(),result.body());
            if (post && !refund && result.status()==200 && !CALLBACK.isBlank()
                    && result.body().contains("\"result\":\"SUCCESS\"")) {
                push(result.body());
            }
        }
    }

    private static void respond(HttpExchange ex,int status,String json) throws IOException {
        var bytes = json.getBytes(UTF_8);
        ex.getResponseHeaders().set("Content-Type","application/json;charset=UTF-8");
        ex.sendResponseHeaders(status,bytes.length);
        ex.getResponseBody().write(bytes);
    }

    private static void push(String json) {
        try {
            if (!CALLBACK.startsWith("https://")) throw new IllegalArgumentException();
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(KEY.getBytes(UTF_8),"HmacSHA256"));
            var signature = HexFormat.of().formatHex(mac.doFinal(json.getBytes(UTF_8)));
            var request = HttpRequest.newBuilder(URI.create(CALLBACK)).timeout(Duration.ofSeconds(4))
                    .header("Content-Type","application/json")
                    .header("X-Service-Key",KEY).header("X-Signature",signature)
                    .POST(HttpRequest.BodyPublishers.ofString(json)).build();
            client.sendAsync(request,HttpResponse.BodyHandlers.discarding()).whenComplete((reply,error) -> {
                if (error != null || reply.statusCode() >= 400) {
                    System.err.println("回调未确认，原流水仍可查询");
                }
            });
        } catch (Exception e) {
            System.err.println("回调未提交，原流水仍可查询");
        }
    }

    private record Result(int status,String body) {}

    private static synchronized Result execute(boolean refund, String queryId,
                                                Map<String,String> input) throws IOException {
        String idKey = refund ? "refundId" : "attemptId";
        String id = input == null ? queryId : input.get(idKey);
        if (input != null) {
            var names = refund ? Set.of("orderId","originalSerial","refundId","amountFen")
                               : Set.of("orderId","attemptId","amountFen");
            if (!names.equals(input.keySet()) || !id.matches("[A-Za-z0-9_-]{1,32}")
                    || !input.get("orderId").matches("[A-Za-z0-9_-]{1,32}")
                    || !input.get("amountFen").matches("[1-9][0-9]{0,6}")) throw new IllegalArgumentException();
        }
        Path file = ROOT.resolve((refund ? "r-" : "p-") + encode(id) + ".json");
        Map<String,String> row = Files.exists(file) ? parse(Files.readAllBytes(file)) : null;
        String mode = config("mode.txt","SUCCESS");
        if ("OFFLINE".equals(mode)) return new Result(503,"{}");
        if (row == null && input == null) {
            // 先封存未到达网关的付款，再按原业务号确认无款。退款允许后续原号重试。
            var absent = Map.of(idKey, id, "result","ABSENT");
            if (!refund) save(file,absent);
            return new Result(404,encodeJson(absent));
        }
        if (row != null && "ABSENT".equals(row.get("result"))) {
            return new Result(404,encodeJson(row));
        }
        if (row != null && input != null && !row.entrySet().containsAll(input.entrySet())) {
            return new Result(409,"{}");
        }
        if (row == null) row = new LinkedHashMap<>(input);
        String previous = row.get("result");
        if (refund) {
            String serial = row.get("originalSerial");
            if (!serial.matches("S[A-Za-z0-9_-]{1,32}")) throw new IllegalArgumentException();
            Path original = ROOT.resolve("p-" + encode(serial.substring(1)) + ".json");
            if (!Files.exists(original)) return new Result(409,"{}");
            var paid = parse(Files.readAllBytes(original));
            for (String field : List.of("orderId", "amountFen")) {
                if (!Objects.equals(paid.get(field),row.get(field))) return new Result(409,"{}");
            }
            if (!serial.equals(paid.get("serial"))) return new Result(409,"{}");
            Path claim = ROOT.resolve("claim-" + encode(serial) + ".json");
            if (Files.exists(claim)) {
                if (!id.equals(parse(Files.readAllBytes(claim)).get("refundId"))) return new Result(409,"{}");
            } else save(claim,Map.of("refundId",id));
            if (!"SUCCESS".equals(previous) && (!"FAILED".equals(previous) || input != null)) {
                String status = switch (mode) {
                    case "REFUND_FAILED" -> "FAILED";
                    case "REFUND_PENDING" -> "PENDING";
                    default -> "SUCCESS";
                };
                row.put("result",status);
                if ("SUCCESS".equals(status)) {
                    row.put("refundSerial","RS"+id);
                    row.put("refundedAt",now().toString());
                }
                save(file,row);
            }
        } else {
            if (previous == null || previous.equals("PENDING")) {
                String status = switch (mode) {
                    case "PENDING" -> "PENDING";
                    case "FAILED" -> "FAILED";
                    default -> "SUCCESS";
                };
                row.put("result",status);
                Instant time = now();
                if (status.equals("SUCCESS")) {
                    Instant paidAt = Instant.parse(config("paidAt.txt",time.toString())).truncatedTo(ChronoUnit.SECONDS);
                    row.put("paidAt",paidAt.toString());
                    row.put("serial","S"+id);
                    if (paidAt.isAfter(time)) time = paidAt;
                }
                row.put("resultAt",time.toString());
                save(file,row);
            }
            if ("MISMATCH".equals(mode)) row.put("amountFen",Long.toString(Long.parseLong(row.get("amountFen"))+1));
        }
        return new Result(200,encodeJson(row));
    }

    private static Instant now() { return Instant.now().truncatedTo(ChronoUnit.SECONDS); }
    private static String config(String name, String fallback) throws IOException {
        Path file = ROOT.resolve(name);
        return Files.exists(file) ? Files.readString(file).replace("\ufeff","").strip() : fallback;
    }
    private static String encode(String id) {
        // 对大小写不敏感的文件系统，大小写不同的业务号也不能映射到同一文件。
        return HexFormat.of().formatHex(id.getBytes(UTF_8));
    }

    private static void save(Path file,Map<String,String> result) throws IOException {
        Path temp = Files.createTempFile(ROOT,"receipt-",".part");
        try {
            try (FileChannel channel = FileChannel.open(temp,StandardOpenOption.WRITE)) {
                var data = ByteBuffer.wrap(encodeJson(result).getBytes(UTF_8));
                while (data.hasRemaining()) channel.write(data);
                channel.force(true);
            }
            Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    // 两个接口只允许业务号、枚举、ISO 时间和整数金额。禁止额外字段、重复键及嵌套对象。
    private static final Pattern FIELD = Pattern.compile("\\s*\"([a-zA-Z]+)\"\\s*:\\s*(?:\"([A-Za-z0-9_:.+\\-]+)\"|([0-9]+))\\s*(,|\\})");
    private static Map<String,String> parse(byte[] bytes) {
        String s = new String(bytes, StandardCharsets.UTF_8).strip();
        if (bytes.length > 2048 || !s.startsWith("{")) throw new IllegalArgumentException();
        var map = new LinkedHashMap<String,String>();
        var matcher = FIELD.matcher(s);
        int cursor=1;
        while (cursor<s.length() && matcher.region(cursor,s.length()).lookingAt()) {
            String name = matcher.group(1);
            boolean amount = name.equals("amountFen");
            if (amount != (matcher.group(3)!=null) || map.put(name,matcher.group(amount?3:2))!=null) {
                throw new IllegalArgumentException();
            }
            cursor = matcher.end();
            if ("}".equals(matcher.group(4)) && cursor == s.length()) return map;
        }
        throw new IllegalArgumentException();
    }
    private static String encodeJson(Map<String,String> fields) {
        var out = new StringJoiner(",","{","}");
        fields.forEach((key,value) -> out.add("\""+key+"\":" + ("amountFen".equals(key) ? value : "\""+value+"\"")));
        return out.toString();
    }
}
