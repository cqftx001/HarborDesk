package io.harbordesk.common.config;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;

/** Without a read timeout, a model that stops answering holds its caller forever. */
@Configuration(proxyBeanMethods = false)
class ModelClientConfig {

  @Bean
  RestClientCustomizer modelTimeouts(@Value("${desk.ai.timeout}") Duration timeout) {
    var factory = new JdkClientHttpRequestFactory(
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()
    );
    factory.setReadTimeout(timeout);
    return builder -> builder.requestFactory(factory);
  }
}
