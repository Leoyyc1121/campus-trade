package campus;

import java.util.TimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class Platform {
    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        String pass=System.getenv("CAMPUS_STORE_PASSWORD");
        if(pass!=null&&System.getProperty("javax.net.ssl.trustStore")!=null)
            System.setProperty("javax.net.ssl.trustStorePassword",pass);
        SpringApplication.run(Platform.class, args);
    }
}
