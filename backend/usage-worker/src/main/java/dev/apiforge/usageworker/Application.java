package dev.apiforge.usageworker;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class Application {
  @org.springframework.context.annotation.Bean
  org.springframework.kafka.listener.CommonErrorHandler retryStorage() {
    return new org.springframework.kafka.listener.DefaultErrorHandler(
        new org.springframework.util.backoff.FixedBackOff(2000, Long.MAX_VALUE));
  }

  public static void main(String[] args) {
    SpringApplication.run(Application.class, args);
  }
}
