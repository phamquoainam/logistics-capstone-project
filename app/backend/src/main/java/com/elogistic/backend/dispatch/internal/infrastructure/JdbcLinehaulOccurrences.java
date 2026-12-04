package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.LinehaulOccurrences;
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
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final boolean enabled;
    private final String environment;

    public JdbcLinehaulOccurrences(DataSource source, boolean enabled, String environment) {
        this.source=Objects.requireNonNull(source);
        this.jdbc=new JdbcTemplate(source);
        this.jdbc.setQueryTimeout(5);
        this.environment=environment;
        this.enabled=enabled && Set.of("LOCAL","TEST").contains(Objects.toString(environment,""));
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
        if(!enabled)throw new Unavailable();
        if(afterPosition<0 || afterPosition>MAX_POSITION || limit<1 || limit>50
            || (!mode.equals("FEED") && !id(selector)))
            throw new IllegalArgumentException("LINEHAUL_SOURCE_QUERY_INVALID");
        Object resource=TransactionSynchronizationManager.getResource(source);
        if(!(resource instanceof ConnectionHolder holder)
            || !TransactionSynchronizationManager.isActualTransactionActive()
            || !Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),Connection.TRANSACTION_READ_COMMITTED))
            throw new Unavailable();
        try {
            if(holder.getConnection().getAutoCommit()
                || holder.getConnection().getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)
                throw new Unavailable();
            String raw=jdbc.queryForObject(
                "SELECT CAST(dispatch.linehaul_occurrences_read(?,?,?,?,?) AS TEXT)",
                String.class,environment,mode,selector,afterPosition,limit);
            Page page=JSON.readValue(Objects.requireNonNull(raw),Page.class);
            validate(page,afterPosition,limit);
            if(mode.equals("SHIPMENT") && page.items().stream().anyMatch(e->!selector.equals(e.shipmentId())))
                throw new Unavailable();
            if(mode.equals("EVENT") && (page.nextPosition()!=null
                || page.items().stream().anyMatch(e->!selector.equals(e.id()))))throw new Unavailable();
            if(TransactionSynchronizationManager.getResource(source)!=resource)throw new Unavailable();
            return page;
        } catch(SQLException | DataAccessException failure) {
            throw new Unavailable();
        } catch(RuntimeException failure) {
            if(failure instanceof Unavailable unavailable)throw unavailable;
            throw new Unavailable();
        }
    }
    private static boolean id(UUID id){return id!=null && !id.equals(new UUID(0,0));}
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
