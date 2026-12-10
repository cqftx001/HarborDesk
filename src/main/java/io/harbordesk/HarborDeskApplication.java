package io.harbordesk;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class HarborDeskApplication {

  public static void main(String[] args) {
    SpringApplication.run(HarborDeskApplication.class, args);
  }
}
