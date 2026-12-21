package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.internal.infrastructure.NativeCodFinalLease.Binding;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Isolated E only. Control passes to three distinct operators, never issue a money command here. */
final class NativeCodRemittance {
    static void schema(Database db,UUID realm) {
        var prepared=com.elogistic.backend.finance.internal.infrastructure.CodReviewEvidencePostgresCases.schema(db,realm);
        var current=prepared.info().current();
        if(current!=null && "98.9".equals(current.getVersion().toString())) {
            prepared=com.elogistic.backend.finance.internal.infrastructure.EFinanceBusinessClockPostgresCases.schema(db,realm);
            prepared.validate();
            if(prepared.info().pending().length!=0)throw denied();
            return;
        }
        if(current!=null && "98.7".equals(current.getVersion().toString())) {
            // Explicitly prepared before fresh Booking. Validate; never reapply or
            // create coverage while changing from FIN-02 to FIN-03.
            prepared.validate();
            if(prepared.info().pending().length!=0)throw denied();
            return;
        }
        var base=db.flyway("91",realm);
        base.validate();
        if(!"91".equals(base.info().current().getVersion().toString()))throw denied();
        var test=Flyway.configure().configuration(db.flyway("96.2",realm).getConfiguration())
                .locations("classpath:db/migration","classpath:remittance-workforce","classpath:cod-remittance-migration")
                .load();
        if(!Arrays.stream(test.info().pending()).map(m->m.getVersion().toString()).toList()
                .equals(List.of("91.1","96","96.1","96.2")))throw denied();
        if(test.migrate().migrationsExecuted!=4)throw denied();
        test.validate();
        if(!"96.2".equals(test.info().current().getVersion().toString()))throw denied();
    }

    static final class Proof {
        private final Instant end;
        private final List<Binding> plan;
        private boolean used;
        private Proof(Instant end,List<Binding> plan){this.end=end;this.plan=plan;}
        Instant end(){return end;}
        synchronized List<Binding> consume(){
            if(used || !Instant.now().isBefore(end))throw denied();
            used=true;
            return plan;
        }
    }

    static List<Binding> plan(UUID ops, UUID driver, UUID clerk, UUID site) {
        var ids=Arrays.asList(ops,driver,clerk,site);
        if(ids.contains(null)||ids.contains(new UUID(0,0))||new HashSet<>(ids).size()!=4)throw denied();
        return List.of(new Binding(ops,site,"COD_CASHIER_ASSIGN"),
                new Binding(driver,site,"COD_REMITTANCE_READ"),new Binding(driver,site,"COD_REMITTANCE_SUBMIT"),
                new Binding(clerk,site,"COD_CASHIER_READ"),new Binding(clerk,site,"COD_CASHIER_COUNT"),
                new Binding(clerk,site,"COD_CASHIER_CLOSE"));
    }

    // Repeat the join after the FIN-02 lease has closed. Never authorize from an observer's success message.
    static Proof afterCollection(DataSource source,NativeCodFinalLease delivery,UUID ops,UUID driver,
            UUID clerk,UUID site,NativeCodCohortProof.Original cod,NativeCodCohortProof.Receipt receipt,
            Instant authorityEnd) {
        var plan=plan(ops,driver,clerk,site);
        if(delivery==null || !delivery.closedAndVerified() || receipt==null || cod==null
                || TransactionSynchronizationManager.isActualTransactionActive())throw denied();
        var end=NativeCodCohortProof.deadline(authorityEnd,cod).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        if(!Instant.now().isBefore(end)||receipt.collectedAt().isBefore(cod.from())
                ||!receipt.collectedAt().isBefore(end))throw denied();
        var jdbc=new JdbcTemplate(source);
        if(!receiptMatches(jdbc,receipt,driver,site,cod,end) || !clean(jdbc,ops,driver,site,end))throw denied();
        delivery.requireDeliveryHandoff();
        return new Proof(end,plan);
    }

    static boolean receiptMatches(JdbcTemplate jdbc,NativeCodCohortProof.Receipt receipt,UUID driver,UUID site,
                                  NativeCodCohortProof.Original cod,Instant end) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT current_database() ~ '^argopost_admin_uat_[a-f0-9]{12}$'
              AND current_user ~ '^runtime_[a-f0-9]{32}$' AND identity.local_staff_environment_matches('TEST')
              AND clock_timestamp() < ? AND (SELECT count(*) FROM finance.cod_collection)=1
              AND (SELECT count(*) FROM finance.cod_collection_item)=2
              AND NOT EXISTS (SELECT FROM finance.cod_cashier_shift_revision)
              AND NOT EXISTS (SELECT FROM finance.cod_remittance_request)
              AND NOT EXISTS (SELECT FROM finance.cod_count_receipt)
              AND (SELECT count(*)=2 AND count(DISTINCT i.pod_id)=2 AND count(DISTINCT i.parcel_id)=2
                FROM finance.cod_collection c
                JOIN finance.cod_obligation o ON o.id=c.obligation_id AND o.environment=c.environment
                JOIN orders.cod_delivery_attempt g ON g.id=c.attempt_id AND g.shipment_id=o.shipment_id
                  AND g.obligation_id=o.id AND g.courier_id=c.courier_id AND g.environment=c.environment
                JOIN finance.cod_collection_item i ON i.collection_id=c.id
                JOIN orders.delivery_attempt a ON a.id=i.delivery_attempt_id AND a.parcel_id=i.parcel_id
                  AND a.shipment_id=g.shipment_id AND a.accepted_pod_id=i.pod_id AND a.actor_id=g.courier_id
                  AND a.assignment_id=g.assignment_id AND a.assignment_version=g.assignment_version
                  AND a.release_movement_id=g.release_movement_id AND a.site_id=g.site_id AND a.delivered_attested
                JOIN orders.delivery_pod_evidence p ON p.id=i.pod_id AND p.screening_status='CLEAN'
                WHERE c.id=? AND c.collected_at=? AND c.courier_id=? AND g.site_id=? AND c.environment='TEST'
                  AND c.cash_confirmed AND c.method='SIMULATED_CASH' AND o.id=? AND o.shipment_id=?
                  AND c.received_vnd=o.amount_vnd AND o.amount_vnd=? AND o.currency='VND')
            """,Boolean.class,Timestamp.from(end),receipt.collectionId(),Timestamp.from(receipt.collectedAt()),
                driver,site,cod.obligation(),cod.shipment(),cod.amountVnd()));
    }
    static boolean clean(JdbcTemplate jdbc,UUID ops,UUID driver,UUID site,Instant end) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT count(*) FILTER (WHERE state='REVOKED' AND effective_to=? AND
                ((account_id=? AND permission='DELIVERY_RELEASE') OR
                 (account_id=? AND permission IN ('DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM',
                     'COD_COLLECTION_READ','COD_COLLECTION_CONFIRM'))))=5
              AND count(DISTINCT account_id) FILTER (WHERE permission='SITE_READ' AND account_id IN (?,?)
                  AND state='ACTIVE' AND effective_from<=clock_timestamp() AND effective_to>=?)=2
              AND count(*) FILTER (WHERE state='ACTIVE' AND permission IN ('COD_CASHIER_ASSIGN',
                  'COD_REMITTANCE_READ','COD_REMITTANCE_SUBMIT','COD_CASHIER_READ','COD_CASHIER_COUNT',
                  'COD_CASHIER_CLOSE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM',
                  'COD_COLLECTION_READ','COD_COLLECTION_CONFIRM'))=0
            FROM dispatch.operational_site_assignment WHERE site_id=?
            """,Boolean.class,Timestamp.from(end),ops,driver,ops,driver,Timestamp.from(end),site));
    }
    // No retry after lost response. Report success only after matching all three operator records.
    static boolean settledAtCounter(JdbcTemplate jdbc,UUID ops,UUID driver,UUID clerk,UUID site,
                                    UUID collection,long vnd,Instant end) {
        plan(ops,driver,clerk,site);
        if(vnd<=0 || collection==null || !Instant.now().isBefore(end))throw denied();
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT count(*)=1
            FROM finance.cod_collection c
            JOIN finance.cod_remittance_item i ON i.collection_id=c.id AND i.previous_request_id IS NULL
            JOIN finance.cod_remittance_request r ON r.id=i.request_id AND r.courier_id=c.courier_id
            JOIN finance.cod_count_receipt t ON t.request_id=r.id AND t.environment=r.environment
            JOIN finance.cod_count_item k ON k.request_id=r.id AND k.collection_id=c.id
            JOIN finance.cod_cashier_shift_revision s ON s.shift_id=r.shift_id AND s.revision=r.shift_version
            JOIN finance.cod_cashier_shift_revision a ON a.shift_id=s.shift_id AND a.revision=1
            JOIN finance.cod_cashier_shift_revision z ON z.shift_id=s.shift_id AND z.revision=s.revision+1
            JOIN finance.cod_shift_close_item x ON x.shift_id=z.shift_id AND x.close_version=z.revision
                AND x.request_id=r.id AND x.collection_id=c.id AND x.count_receipt_id=t.id
            WHERE c.id=? AND c.received_vnd=? AND c.courier_id=? AND c.environment='TEST'
              AND r.environment=c.environment AND c.cash_confirmed AND c.method='SIMULATED_CASH'
              AND a.station_id=? AND a.actor_id=? AND a.cashier_id=? AND a.shift_action='ASSIGN'
              AND s.shift_action='OPEN' AND s.revision=2 AND s.station_id=a.station_id AND s.actor_id=a.cashier_id
              AND s.cashier_id=a.cashier_id AND t.cashier_id=a.cashier_id AND z.cashier_id=a.cashier_id
              AND z.actor_id=a.cashier_id AND z.station_id=a.station_id AND z.closed AND z.shift_action='CLOSE'
              AND a.environment='TEST' AND s.environment='TEST' AND z.environment='TEST'
              AND a.assignment_id=s.assignment_id AND s.assignment_id=z.assignment_id AND x.holder='CASHIER'
              AND i.declared_vnd=c.received_vnd AND i.due_vnd=c.received_vnd AND r.item_count=1
              AND k.counted_vnd=c.received_vnd AND k.accepted_vnd=c.received_vnd
              AND k.outstanding_vnd=0 AND k.excess_vnd=0 AND k.discrepancy_id IS NULL
              AND z.item_count=1 AND z.pending_count=0 AND z.discrepancy_count=0
              AND z.due_vnd=c.received_vnd AND z.declared_vnd=c.received_vnd
              AND z.counted_vnd=c.received_vnd AND z.accepted_vnd=c.received_vnd
              AND c.collected_at<=a.recorded_at AND a.recorded_at<=s.recorded_at AND s.recorded_at<=r.recorded_at
              AND r.recorded_at<=t.recorded_at AND t.recorded_at<=z.recorded_at
              AND s.starts_at<=s.recorded_at AND z.recorded_at<s.ends_at AND s.ends_at<=? AND clock_timestamp()<?
              AND (SELECT count(*) FROM finance.cod_cashier_shift_revision)=3
              AND (SELECT count(*) FROM finance.cod_remittance_request)=1
              AND (SELECT count(*) FROM finance.cod_count_receipt)=1
              AND (SELECT count(*) FROM finance.cod_shift_close_item)=1
            """,Boolean.class,collection,vnd,driver,site,ops,clerk,Timestamp.from(end),Timestamp.from(end)));
    }

    static IllegalStateException denied(){return new IllegalStateException("E_FIN03_PROOF_REQUIRED");}
}
