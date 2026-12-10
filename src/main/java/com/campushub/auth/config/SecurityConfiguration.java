package com.campushub.auth.config;

import com.campushub.auth.security.JwtAuthenticationFilter;
import com.campushub.auth.security.RestAuthenticationEntryPoint;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import org.springframework.security.authorization.AuthorityAuthorizationManager;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration(proxyBeanMethods = false)
public class SecurityConfiguration {

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            JwtAuthenticationFilter jwtAuthenticationFilter,
            RestAuthenticationEntryPoint authenticationEntryPoint
    )
        throws Exception {
        // USER is the stored OP role. MANAGER inherits all OP operations.
        var employee = AuthorityAuthorizationManager.<RequestAuthorizationContext>hasRole("USER");
        employee.setRoleHierarchy(RoleHierarchyImpl.fromHierarchy("ROLE_MANAGER > ROLE_USER"));
        http
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session
                        .sessionCreationPolicy(
                                SessionCreationPolicy.STATELESS
                        ))
                .requestCache(AbstractHttpConfigurer::disable)
                .exceptionHandling(exception -> exception
                        .authenticationEntryPoint(authenticationEntryPoint))
                .addFilterBefore(
                        jwtAuthenticationFilter,
                        UsernamePasswordAuthenticationFilter.class
                )
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(HttpMethod.POST,"/api/auth/login", "/api/auth/token/refresh",
                                "/api/auth/register", "/api/auth/email-verification/confirm",
                                "/api/auth/email-verification/resend").permitAll()
                        .requestMatchers(HttpMethod.GET, "/", "/index.html", "/app.js", "/style.css", "/error").permitAll()
                        .requestMatchers("/api/reports/**").hasRole("MANAGER")
                        .requestMatchers("/api/auth/password-reset/**").denyAll()
                        .requestMatchers("/api/**").access(employee)
                        .anyRequest().authenticated()
                );

        return http.build();
    }
}
