package io.harbordesk;

import com.campushub.auth.security.LoginAttemptLimiter;
import com.campushub.auth.token.AccessTokenRegistry;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={
    "spring.datasource.url=jdbc:h2:mem:desk-roles;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
    "desk.demo=true","desk.smtp=false","desk.mq=false"})
@AutoConfigureMockMvc
class EmployeeRolesTest {
    @Autowired MockMvc http;
    @Autowired ObjectMapper mapper;
    @MockBean AccessTokenRegistry registry;
    @MockBean LoginAttemptLimiter limiter;

    private String login(String username,String password) throws Exception {
        when(registry.isCurrent(any(),any(),any())).thenReturn(true);
        var response=http.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(java.util.Map.of("identifier",username,"password",password))))
                .andExpect(status().isOk()).andReturn().getResponse();
        return "Bearer "+mapper.readTree(response.getContentAsString()).at("/data/accessToken").asText();
    }

    @Test void signupGrantsOnlyEmployeeAccess() throws Exception {
        String registration="""
            {"username":"new.employee","email":"new@example.invalid","password":"Registration.42","role":"MANAGER"}
            """;
        http.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(registration))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.emailVerificationRequired").value(false));
        String employee=login("new.employee","Registration.42");
        http.perform(get("/api/desk").header("Authorization",employee))
                .andExpect(status().isOk()).andExpect(jsonPath("$.manager").value(false))
                .andExpect(jsonPath("$.email").value("new@example.invalid"))
                .andExpect(jsonPath("$.emailVerified").value(false));
        http.perform(get("/api/reports/today").header("Authorization",employee)).andExpect(status().isForbidden());
        http.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(registration))
                .andExpect(status().isConflict());
    }
    @Test void signupRequiresAnEmail() throws Exception {
        http.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"no.email\",\"password\":\"Registration.42\"}"))
                .andExpect(status().isBadRequest());
    }
    @Test void managerCanUseBothLevels() throws Exception {
        String manager=login("manager","HarborDemo123");
        http.perform(get("/api/shipments").header("Authorization",manager)).andExpect(status().isOk());
        http.perform(get("/api/reports/today").header("Authorization",manager)).andExpect(status().isOk());
        http.perform(get("/api/reports/today")).andExpect(status().isUnauthorized());
    }
}
