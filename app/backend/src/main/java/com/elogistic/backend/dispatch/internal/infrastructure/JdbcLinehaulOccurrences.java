package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.LinehaulOccurrences;
import com.elogistic.backend.dispatch.api.LinehaulRoutingOccurrence;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;

/** One bounded owner-function call; no private relation SQL or human impersonation. */
public final class JdbcLinehaulOccurrences implements LinehaulOccurrences {
    private static final long MAX_POSITION=9007199254740991L;
    private static final JsonMapper JSON=JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
        .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();
    private static final JsonMapper ROUTING_JSON=JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
        .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
        .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
        .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS).build();
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final boolean enabled;
    private final boolean lifecycleEnabled;
    private final boolean routingEnabled;
    private final String environment;

    public JdbcLinehaulOccurrences(DataSource source, boolean enabled, String environment) {
        this(source,enabled,environment,false);
    }
    public JdbcLinehaulOccurrences(DataSource source,boolean enabled,String environment,boolean lifecycleEnabled) {
        this(source,enabled,environment,lifecycleEnabled,false);
    }
    /** Retained routing is separately enabled, independent of stopped physical writers. */
    public JdbcLinehaulOccurrences(DataSource source,boolean enabled,String environment,boolean lifecycleEnabled,boolean routingEnabled) {
        this.source=Objects.requireNonNull(source);
        this.jdbc=new JdbcTemplate(source);
        this.jdbc.setQueryTimeout(5);
        this.environment=environment;
        this.enabled=enabled && Set.of("LOCAL","TEST").contains(Objects.toString(environment,""));
        this.lifecycleEnabled=this.enabled&&lifecycleEnabled;
        this.routingEnabled=routingEnabled&&Set.of("LOCAL","TEST").contains(Objects.toString(environment,""));
    }
    @Override public Page read(long afterPosition, int limit) {
        return query("FEED",null,afterPosition,limit);
    }
    @Override public Page forShipment(UUID shipmentId, long afterPosition, int limit) {
        return query("SHIPMENT",shipmentId,afterPosition,limit);
    }
    @Override public Optional<Occurrence> find(UUID eventId) {
        return query("EVENT",eventId,0,1).items().stream().findFirst();
    }
    private Page query(String mode, UUID selector, long afterPosition, int limit) {
        String body=raw(mode,selector,afterPosition,limit);
        try {
            Page page=JSON.readValue(body,Page.class);
            validate(page,afterPosition,limit);
            if(mode.equals("SHIPMENT") && page.items().stream().anyMatch(e->!selector.equals(e.shipmentId())))throw new Unavailable();
            if(mode.equals("EVENT") && (page.nextPosition()!=null || page.items().stream().anyMatch(e->!selector.equals(e.id()))))throw new Unavailable();
            return page;
        } catch(RuntimeException failure) {
            if(failure instanceof Unavailable)throw failure;
            throw new Unavailable();
        }
    }
    @Override public LifecyclePage readLifecycle(long after,int limit){return lifecycle("FEED_LIFECYCLE",null,after,limit);}
    @Override public LifecyclePage forShipmentLifecycle(UUID shipment,long after,int limit){return lifecycle("SHIPMENT_LIFECYCLE",shipment,after,limit);}
    @Override public Optional<LifecycleOccurrence> findLifecycle(UUID event){return lifecycle("EVENT_LIFECYCLE",event,0,1).items().stream().findFirst();}
    private LifecyclePage lifecycle(String mode,UUID selector,long after,int limit){
        String body=raw(mode,selector,after,limit);
        try {
            LifecyclePage page=JSON.readValue(body,LifecyclePage.class);
            validateLifecycle(page,after,limit);
            if(mode.equals("SHIPMENT_LIFECYCLE")&&page.items().stream().anyMatch(e->!selector.equals(e.shipmentId())))throw new Unavailable();
            if(mode.equals("EVENT_LIFECYCLE")&&(page.nextPosition()!=null||page.items().stream().anyMatch(e->!selector.equals(e.id()))))throw new Unavailable();
            return page;
        }catch(RuntimeException failure){
            if(failure instanceof Unavailable)throw failure;
            throw new Unavailable();
        }
    }
    @Override public RoutingPage readRouting(long after,int limit){return routing("FEED_ROUTING",null,after,limit);}
    @Override public RoutingPage forShipmentRouting(UUID shipment,long after,int limit){return routing("SHIPMENT_ROUTING",shipment,after,limit);}
    @Override public Optional<LinehaulRoutingOccurrence> findRouting(UUID event){return routing("EVENT_ROUTING",event,0,1).items().stream().findFirst();}
    private RoutingPage routing(String mode,UUID selector,long after,int limit){
        String body=raw(mode,selector,after,limit);
        try {
            RoutingPage page=ROUTING_JSON.readValue(body,RoutingPage.class);
            validateRouting(page,after,limit);
            if(mode.equals("SHIPMENT_ROUTING")&&page.items().stream().anyMatch(e->!selector.equals(e.shipmentId())))throw new Unavailable();
            if(mode.equals("EVENT_ROUTING")&&(page.nextPosition()!=null||page.items().stream().anyMatch(e->!selector.equals(e.id()))))throw new Unavailable();
            return page;
        }catch(RuntimeException failure){throw new Unavailable();}
    }
    private static void validateRouting(RoutingPage page,long after,int limit){
        if(page==null||page.items().size()>limit)throw new Unavailable();
        long previous=after;var identities=new HashSet<UUID>();var groups=new HashSet<String>();
        for(LinehaulRoutingOccurrence event:page.items()){
            if(event==null||!"LINEHAUL_ROUTING_OCCURRENCE_1".equals(event.schemaVersion())
                ||!id(event.id())||!identities.add(event.id())||event.position()<=previous||event.position()>MAX_POSITION
                ||!id(event.shipmentId())||!id(event.tripId())||!id(event.rerouteRevisionId())
                ||event.routeVersion()<1||event.routeVersion()>MAX_POSITION
                ||event.type()!=LinehaulRoutingOccurrence.Type.LINEHAUL_REROUTE_APPROVED||event.occurredAt()==null
                ||event.siteCode()==null||!event.siteCode().matches("[A-Z0-9][A-Z0-9_-]{0,63}")
                ||event.parcelIds().isEmpty()||event.parcelIds().size()>200||event.parcelIds().stream().anyMatch(p->!id(p))
                ||new HashSet<>(event.parcelIds()).size()!=event.parcelIds().size()
                ||!groups.add(event.tripId()+":"+event.routeVersion()+":"+event.shipmentId()))throw new Unavailable();
            previous=event.position();
        }
        if(page.nextPosition()!=null&&(page.items().size()!=limit||page.nextPosition()!=previous))throw new Unavailable();
    }
    private String raw(String mode,UUID selector,long afterPosition,int limit){
        if(mode.endsWith("_ROUTING")?!routingEnabled:(!enabled || (mode.endsWith("_LIFECYCLE")&&!lifecycleEnabled)))throw new Unavailable();
        if(afterPosition<0 || afterPosition>MAX_POSITION || limit<1 || limit>50
            || (!mode.startsWith("FEED") && !id(selector)))
            throw new IllegalArgumentException("LINEHAUL_SOURCE_QUERY_INVALID");
        Object resource=TransactionSynchronizationManager.getResource(source);
        if(!(resource instanceof ConnectionHolder holder)
            || !TransactionSynchronizationManager.isActualTransactionActive()
            || !Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),Connection.TRANSACTION_READ_COMMITTED))
            throw new Unavailable();
        try {
            Connection joined=holder.getConnection();
            if(joined.getAutoCommit()
                || joined.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)
                throw new Unavailable();
            String raw=jdbc.queryForObject(
                "SELECT CAST(dispatch.linehaul_occurrences_read(?,?,?,?,?) AS TEXT)",
                String.class,environment,mode,selector,afterPosition,limit);
            if(TransactionSynchronizationManager.getResource(source)!=resource || holder.getConnection()!=joined
                || !TransactionSynchronizationManager.isActualTransactionActive()
                || joined.getAutoCommit() || joined.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)throw new Unavailable();
            if(mode.endsWith("_ROUTING")&&!Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),Connection.TRANSACTION_READ_COMMITTED))throw new Unavailable();
            return Objects.requireNonNull(raw);
        } catch(SQLException | DataAccessException failure) {
            throw new Unavailable();
        } catch(RuntimeException failure) {
            if(failure instanceof Unavailable unavailable)throw unavailable;
            throw new Unavailable();
        }
    }
    private static boolean id(UUID id){return id!=null && !id.equals(new UUID(0,0));}
    private static void validateLifecycle(LifecyclePage page,long after,int limit){
        if(page==null||page.items().size()>limit)throw new Unavailable();
        long previous=after;var identities=new HashSet<UUID>();var causes=new HashSet<String>();
        for(LifecycleOccurrence event:page.items()){
            if(event==null||!id(event.id())||!identities.add(event.id())||event.position()<=previous||event.position()>MAX_POSITION
                || !id(event.shipmentId())||!id(event.tripId())||!id(event.movementId())||!id(event.causeId())||event.type()==null||event.causeKind()==null
                || event.occurredAt()==null||event.siteCode()==null||!event.siteCode().matches("[A-Z0-9][A-Z0-9_-]{0,63}")
                || event.parcelIds().isEmpty()||event.parcelIds().size()>200||event.parcelIds().stream().anyMatch(p->!id(p))
                || new HashSet<>(event.parcelIds()).size()!=event.parcelIds().size()
                || !causes.add(event.causeKind()+":"+event.causeId()+":"+event.shipmentId()))throw new Unavailable();
            CauseKind expected=switch(event.type()){
                case HANDOVER_CONFIRMED->CauseKind.OUTBOUND_HANDOVER;
                case DEPARTED,ARRIVED->CauseKind.TRANSPORT_EVENT;
                case RECEIVING_CONFIRMED->CauseKind.RECEIVING_RECEIPT;
            };
            if(event.causeKind()!=expected || (expected==CauseKind.OUTBOUND_HANDOVER&&!event.causeId().equals(event.movementId())))throw new Unavailable();
            previous=event.position();
        }
        if(page.nextPosition()!=null&&(page.items().size()!=limit||page.nextPosition()!=previous))throw new Unavailable();
    }
    private static void validate(Page page,long after,int limit) {
        if(page==null || page.items().size()>limit)throw new Unavailable();
        long previous=after;
        var identities=new HashSet<UUID>();
        var causes=new HashSet<String>();
        for(Occurrence event:page.items()) {
            if(event==null || !id(event.id()) || !identities.add(event.id())
                || event.position()<=previous || event.position()>MAX_POSITION
                || !id(event.shipmentId()) || !id(event.tripId()) || !id(event.movementId())
                || event.type()!=Type.HANDOVER_CONFIRMED || event.occurredAt()==null
                || event.siteCode()==null || !event.siteCode().matches("[A-Z0-9][A-Z0-9_-]{0,63}")
                || event.parcelIds().isEmpty() || event.parcelIds().size()>200
                || event.parcelIds().stream().anyMatch(p->!id(p))
                || new HashSet<>(event.parcelIds()).size()!=event.parcelIds().size()
                || !causes.add(event.movementId()+":"+event.shipmentId()))throw new Unavailable();
            previous=event.position();
        }
        if(page.nextPosition()!=null && (page.items().size()!=limit || page.nextPosition()!=previous))
            throw new Unavailable();
    }
}
