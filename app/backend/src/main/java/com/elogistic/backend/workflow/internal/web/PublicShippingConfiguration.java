package com.elogistic.backend.workflow.internal.web;

import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/** Exact anonymous read-only simulation endpoints; no Customer/System admission change. */
@Configuration @Profile("customer")
public class PublicShippingConfiguration {
    @Bean @Order(-29) SecurityFilterChain publicShippingChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/api/v1/public/shipping/**")
            .csrf(c -> c.disable()).httpBasic(c -> c.disable()).formLogin(c -> c.disable())
            .requestCache(c -> c.disable())
            .sessionManagement(c -> c.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(c -> c
                .requestMatchers(HttpMethod.GET, "/api/v1/public/shipping/catalog").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/public/shipping/estimates").permitAll()
                .anyRequest().denyAll());
        return http.build();
    }
}
