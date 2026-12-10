package io.harbordesk.auth.config;

import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@Configuration(proxyBeanMethods = false)
@EntityScan(basePackages = "io.harbordesk.auth")
@EnableJpaRepositories(basePackages = "io.harbordesk.auth")
@EnableConfigurationProperties({
        JwtProperties.class,
        LoginSessionProperties.class,
        LoginRateLimitProperties.class,
        RefreshCookieProperties.class
})
public class AuthModuleConfiguration {

}
