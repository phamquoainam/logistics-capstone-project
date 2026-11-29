package com.elogistic.backend.platform.internal.infrastructure;

import com.elogistic.backend.platform.api.AdminConfigurationFacts;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;

/** Explicit allowlist, captured once at successful startup; no request-time Environment reads. */
public final class StartupConfigurationFacts implements AdminConfigurationFacts {
    public static final String ENABLED="platform.admin-configuration-read.enabled";
    private final Environment source;private final Clock clock;private final boolean enabled;private final String environment;
    private volatile Snapshot snapshot;private boolean captured;
    public StartupConfigurationFacts(Environment source,Clock clock){
        this.source=Objects.requireNonNull(source);this.clock=Objects.requireNonNull(clock);enabled=enabled(source);
        environment=enabled?source.getRequiredProperty("identity.admin-dashboard.environment"):"DISABLED";
    }
    public static boolean enabled(Environment e){
        if(!flag(e,ENABLED))return false;
        var profiles=new HashSet<String>();for(String p:e.getActiveProfiles())profiles.add(p.toLowerCase(Locale.ROOT));
        if(!profiles.containsAll(Set.of("identity","postgres"))||profiles.stream().anyMatch(Set.of("production","prod","demo","migration")::contains)
            ||!"SANDBOX".equals(e.getProperty("customer.rollout"))||!flag(e,"identity.admin-dashboard.enabled")||!flag(e,"server.ssl.enabled")
            ||!Set.of("LOCAL","TEST").contains(e.getProperty("identity.admin-dashboard.environment","DISABLED"))
            ||!"NONE".equalsIgnoreCase(e.getProperty("server.forward-headers-strategy","NONE")))throw new IllegalStateException("CONFIGURATION_READ_LOCAL_TEST_REQUIRED");
        return true;
    }
    private static boolean flag(Environment e,String key){
        String value=e.getProperty(key,"false");if(!Set.of("true","false").contains(value))throw new IllegalStateException("CONFIGURATION_READ_CONFIGURATION_INVALID");return value.equals("true");
    }
    @EventListener(ApplicationReadyEvent.class)
    public synchronized void capture(){
        if(captured)return;captured=true;if(!enabled)return;
        try{
            var flags=new ArrayList<Flag>();
            for(String key:KEYS)flags.add(new Flag(key,key.substring(0,key.indexOf('.')),"BOOLEAN","NON_SECRET_OPERATIONAL_METADATA",flag(source,key)));
            snapshot=new Snapshot(environment,clock.instant().truncatedTo(ChronoUnit.MICROS),flags);
        }catch(RuntimeException unavailable){snapshot=null;} // Owners retain their own startup policies; never fabricate false/partial rows.
    }
    @Override public Snapshot read(Access access){
        access.requireConfigurationRead();Snapshot current=snapshot;
        if(current==null||!current.environment().equals(access.environment()))throw new Unavailable();
        access.requireConfigurationRead();return current;
    }
}
