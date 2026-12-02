package com.elogistic.backend.identity.internal;

import java.util.Locale;
import java.util.Set;
import org.springframework.core.env.Environment;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/** Accepted M0-v1 composition gates, never an authority or an operator credential. */
final class ProductionNetworkRequirements {
    private ProductionNetworkRequirements(){}
    static boolean verify(DataSource source,Environment environment){
        if(!enabled(environment))return false;
        try{
            String current=environment.getRequiredProperty("identity.admin-dashboard.environment");var jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(3);
            if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT identity.local_admin_environment_matches(?) AND identity.local_staff_environment_matches(?) AND has_function_privilege(current_user,'identity.network_actor_bound(uuid,uuid,bigint,uuid,text)','EXECUTE')",Boolean.class,current,current)))throw new IllegalStateException();
            return true;
        }catch(RuntimeException invalid){throw new IllegalStateException("NETWORK_RUNTIME_BINDING_REQUIRED");}
    }
    static boolean enabled(Environment environment){
        String network=environment.getProperty("dispatch.network-write.enabled","false");
        String coverage=environment.getProperty("merchant.network-coverage-write.enabled","false");
        if(!Set.of("true","false").contains(network)||!Set.of("true","false").contains(coverage))throw new IllegalStateException("NETWORK_CONFIGURATION_INVALID");
        if(network.equals("false")&&coverage.equals("false"))return false;
        var profiles=Set.of(environment.getActiveProfiles());
        String current=environment.getProperty("identity.admin-dashboard.environment","DISABLED");
        if(!network.equals("true")||!profiles.containsAll(Set.of("customer","identity","postgres"))
            ||profiles.stream().anyMatch(p->Set.of("prod","production","demo","migration").contains(p.toLowerCase(Locale.ROOT)))
            ||!"SANDBOX".equals(environment.getProperty("customer.rollout"))||!Set.of("LOCAL","TEST").contains(current)
            ||!"true".equals(environment.getProperty("identity.admin-dashboard.enabled"))||!"true".equals(environment.getProperty("server.ssl.enabled"))
            ||!"NONE".equalsIgnoreCase(environment.getProperty("server.forward-headers-strategy","NONE"))
            ||!ProductionOperationsConfiguration.enabled(environment)||!current.equals(environment.getProperty("identity.operations.environment")))
            throw new IllegalStateException("NETWORK_LOCAL_TEST_ISOLATION_REQUIRED");
        return true;
    }
}
