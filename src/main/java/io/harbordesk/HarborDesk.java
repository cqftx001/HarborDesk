package io.harbordesk;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(
  scanBasePackages = { "io.harbordesk", "com.campushub.auth" }
)
@EnableScheduling
public class HarborDesk {

  public static void main(String[] args) {
    SpringApplication.run(HarborDesk.class, args);
  }
}
