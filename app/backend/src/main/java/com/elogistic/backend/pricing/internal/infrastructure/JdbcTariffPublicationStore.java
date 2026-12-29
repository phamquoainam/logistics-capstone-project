package com.elogistic.backend.pricing.internal.infrastructure;

import com.elogistic.backend.pricing.api.*;
import com.elogistic.backend.pricing.api.TariffPublications.*;
import com.elogistic.backend.pricing.internal.application.port.TariffPublicationStore;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/** Pricing-owned SQL only; every access verifies the exact Identity-owned physical resource. */
public final class JdbcTariffPublicationStore implements TariffPublicationStore {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final TariffPublicationExecution execution;
    private final JdbcPilotQuoteStore quotes;
    private final Clock clock;
    public JdbcTariffPublicationStore(DataSource source, TariffPublicationExecution execution, JdbcPilotQuoteStore quotes, Clock clock) {
        this.source=Objects.requireNonNull(source);this.execution=Objects.requireNonNull(execution);
        this.quotes=Objects.requireNonNull(quotes);this.clock=Objects.requireNonNull(clock);jdbc=new JdbcTemplate(source);
    }
    private TariffPublicationExecution.Facts facts() {
        if(!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly())
            throw new IllegalStateException("PRICING_PHYSICAL_WRITE_TRANSACTION_REQUIRED");
        return execution.requirePhysical(TransactionSynchronizationManager.getResource(source));
    }
    @Override public void requireJoinedWriteTransaction(){facts();}
    @Override public Catalog catalog(RoadService service){
        facts();
        var routes=execution.routes(TransactionSynchronizationManager.getResource(source),service);
        var now=clock.instant();
        var rules=service==RoadService.ROAD_STANDARD ? quotes.rules(now) : quotes.dropOffOffers(now).get(service);
        if (rules==null) throw new TariffPublicationFailure(TariffPublicationFailure.Code.PILOT_DISABLED);
        facts();
        return new Catalog(routes,rules);
    }
    @Override public void lockService(String service){
        facts();jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(CAST(? AS text),730051))",(r,n)->0,"tariff-publication:"+service);facts();
    }
    @Override public Optional<Receipt> receipt(UUID actor,UUID key){
        if(!facts().actor().equals(actor))throw new IllegalStateException("PRICING_ACTOR_BINDING_REQUIRED");
        var result=jdbc.query("SELECT receipt::text FROM pricing.tariff_command_receipt WHERE actor_id=? AND operation_key=?",(r,n)->JSON.readValue(r.getString(1),Receipt.class),actor,key).stream().findFirst();
        facts();return result;
    }
    @Override public Optional<Draft> draftForUpdate(UUID id){
        // The service advisory lock serializes commands; the narrow writer locks/CASes the row.
        // SELECT FOR UPDATE here would require granting forbidden direct runtime UPDATE.
        facts();var result=jdbc.query("SELECT snapshot::text FROM pricing.tariff_draft WHERE id=?",(r,n)->JSON.readValue(r.getString(1),Draft.class),id).stream().findFirst();facts();return result;
    }
    @Override public boolean publicationAt(String service,Instant at){
        facts();boolean result=Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM pricing.pilot_tariff_version WHERE service_code=? AND effective_from=?)",Boolean.class,service,Timestamp.from(at)));facts();return result;
    }
    @Override public List<Draft> page(String service,String dataset,int page){
        facts();var rows=jdbc.query("SELECT snapshot::text FROM pricing.tariff_draft WHERE service_code=? AND dataset_version=? ORDER BY updated_at DESC,id DESC LIMIT 21 OFFSET ?",(r,n)->JSON.readValue(r.getString(1),Draft.class),service,dataset,Math.multiplyExact(page,20));facts();return List.copyOf(rows);
    }
    private void audit(UUID actor,UUID draft,boolean preview){
        var f=facts();if(!f.actor().equals(actor))throw new IllegalStateException("PRICING_ACTOR_BINDING_REQUIRED");
        jdbc.query("SELECT pricing.audit_tariff_read(?,?,?,?,?,?)",(r,n)->0,f.actor(),f.session(),f.request(),f.permissionVersion(),draft,preview);facts();
    }
    @Override public void previewAudit(UUID actor,UUID draft,Scope route,Instant at){audit(actor,draft,true);}
    @Override public void readAudit(UUID actor,UUID draft){audit(actor,draft,false);}
    @Override public void commit(Draft before,Draft after,Publication publication,Receipt receipt){
        var f=facts();if(!f.actor().equals(receipt.actor()))throw new IllegalStateException("PRICING_ACTOR_BINDING_REQUIRED");
        jdbc.query("SELECT pricing.commit_tariff_mutation(CAST(? AS jsonb),CAST(? AS jsonb),CAST(? AS jsonb),CAST(? AS jsonb),?,?,?,?)",(r,n)->0,
            before==null?null:JSON.writeValueAsString(before),JSON.writeValueAsString(after),publication==null?null:JSON.writeValueAsString(publication),JSON.writeValueAsString(receipt),f.actor(),f.session(),f.request(),f.permissionVersion());
        facts();
    }
    @Override public String toString(){return "JdbcTariffPublicationStore[redacted]";}
}
