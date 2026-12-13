package io.harbordesk;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import io.harbordesk.auth.security.LoginAttemptLimiter;
import io.harbordesk.auth.token.AccessTokenRegistry;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;

/** Over real HTTP: MockMvc never makes the second dispatch to /error where this once broke. */
@SpringBootTest(
  webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
  properties = {
    "spring.datasource.url=jdbc:h2:mem:error-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "desk.lookup-ms=3600000",
    "desk.scan-ms=3600000",
    "desk.arrival-ms=3600000",
    "desk.demo=true",
    "desk.smtp=false",
    "desk.mq=false",
  }
)
class ErrorResponseTest {

  @Autowired TestRestTemplate http;
  @MockBean AccessTokenRegistry registry;
  @MockBean LoginAttemptLimiter limiter;

  @Test
  void aRefusedRequestSaysWhyInsteadOfAskingForALogin() {
    when(registry.isCurrent(any(), any(), any())).thenReturn(true);
    var login = http.postForObject(
      "/api/auth/login",
      Map.of("identifier", "operator", "password", "HarborDemo123"),
      JsonNode.class
    );
    var headers = new HttpHeaders();
    headers.setBearerAuth(login.at("/data/accessToken").asText());
    var empty = Map.of("shipmentIds", List.of());

    var refused = http.postForEntity("/api/notices", new HttpEntity<>(empty, headers), JsonNode.class);
    assertEquals(400, refused.getStatusCode().value());
    assertEquals("选择同一客户的货柜和收货日期", refused.getBody().path("message").asText());

    assertEquals(401, http.getForEntity("/api/shipments", JsonNode.class).getStatusCode().value());
  }
}
