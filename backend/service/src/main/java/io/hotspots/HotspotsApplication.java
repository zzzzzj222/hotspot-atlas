package io.hotspots;

import java.time.Clock;
import java.util.Arrays;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class HotspotsApplication {
    public static void main(String[] args) {
        if (Arrays.stream(args).anyMatch(arg -> arg.startsWith("--copy-data"))) {
            System.exit(DataTransfer.run(args));
            return;
        }
        SpringApplication.run(HotspotsApplication.class, args);
    }

    @Bean Clock clock() { return Clock.systemUTC(); }
}
