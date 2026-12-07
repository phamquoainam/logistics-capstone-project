package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.workflow.internal.application.port.PublicShippingReads;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.context.annotation.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.env.Environment;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Exact anonymous read-only simulation endpoints; no Customer/System admission change. */
@Configuration @Profile("customer")
public class PublicShippingConfiguration {
    @Bean @Primary PublicShippingReads publicShippingReads(DataSource source) {
        var manager = new DataSourceTransactionManager(source);
        manager.setEnforceReadOnly(true);
        var read = new TransactionTemplate(manager);
        read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        return new PublicShippingReads() {
            @Override public <T> T read(Supplier<T> operation) { return read.execute(status -> operation.get()); }
            @Override public <T>T readSnapshot(java.util.function.Function<java.time.Instant,T> operation){return read.execute(status->operation.apply(new org.springframework.jdbc.core.JdbcTemplate(source).queryForObject("SELECT transaction_timestamp()",java.sql.Timestamp.class).toInstant()));}
        };
    }
    /** The foundation/Coverage/Estimate snapshot remains repeatable-read. Only
     * the explicitly enabled retained Tracking adapter joins its published RC
     * source contract and validates immutable base/scope before/after that read. */
    @Bean("publicTrackingReads") PublicShippingReads publicTrackingReads(DataSource source,@Qualifier("publicShippingReads")PublicShippingReads foundation,Environment environment){
        if(PublicLinehaulTrackingConfiguration.deliveryRequested(environment))PublicLinehaulTrackingConfiguration.deliveryPolicy(environment);
        if(!PublicLinehaulTrackingConfiguration.requested(environment))return foundation;
        PublicLinehaulTrackingConfiguration.policy(environment);
        var manager=new DataSourceTransactionManager(source);manager.setEnforceReadOnly(true);
        var read=new TransactionTemplate(manager);read.setReadOnly(true);read.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);read.setTimeout(10);
        return new PublicShippingReads(){public <T>T read(Supplier<T> operation){return read.execute(s->operation.get());}};
    }
    @Bean @Order(-29) SecurityFilterChain publicShippingChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/api/v1/public/shipping/**","/api/v1/public/network/**","/api/v1/public/tracking/**")
            .csrf(c -> c.disable()).httpBasic(c -> c.disable()).formLogin(c -> c.disable())
            .requestCache(c -> c.disable())
            .sessionManagement(c -> c.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(c -> c
                .requestMatchers(HttpMethod.GET, "/api/v1/public/shipping/catalog").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/public/network/stations","/api/v1/public/network/coverage").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/public/shipping/estimates").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/public/tracking/lookup").permitAll()
                .anyRequest().denyAll());
        return http.build();
    }
}
