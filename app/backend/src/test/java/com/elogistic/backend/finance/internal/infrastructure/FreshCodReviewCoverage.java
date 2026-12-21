package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodCaseAccess.Binding;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** One fresh isolated TEST Booking. Attests source coverage, never a clear control
 * or a freight balance. No default bean, HTTP, grants or reviewer impersonation. */
public final class FreshCodReviewCoverage implements JdbcBusinessCodBookings.FreshCoverage {
    private record Issued(ConnectionHolder holder, Thread thread, JdbcCodReviewEvidence.Scope scope) {}
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final UUID organization;
    private final ReconciliationReadTransaction transactions;
    private final JdbcCodReviewEvidence store;
    private Issued issued;
    private record Committed(JdbcCodReviewEvidence.Scope scope, JdbcCodReviewEvidence.Document origin) {}
    private Committed committed;
    private boolean uncertain;

    public FreshCodReviewCoverage(DataSource source, UUID organization) {
        this.organization=Objects.requireNonNull(organization);
        if (organization.equals(new UUID(0,0))) throw new Unavailable();
        this.source=Objects.requireNonNull(source);
        jdbc=new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
        transactions=new ReconciliationReadTransaction(source,"TEST");
        store=new JdbcCodReviewEvidence(source,"TEST",new JdbcCodReviewEvidence.Source() {
            public JdbcCodReviewEvidence.Document booking(Object resource, JdbcCodReviewEvidence.Scope scope) {
                return original(resource,scope);
            }
            public JdbcCodReviewEvidence.Review verified(Object resource, Binding binding, UUID document, long version) {
                // An initial source document cannot approve controls, deductions or payout.
                throw new Unavailable();
            }
        });
    }

    /** Explicit TEST host binding. Host shutdown must not replace the issuing
     * DataSource or create another store for a later Finance phase. */
    public void install(org.springframework.context.ConfigurableApplicationContext host) {
        var beans=host.getBeanFactory();
        var registered=beans.getBeanNamesForType(FreshCodReviewCoverage.class,true,false);
        if(host.isActive() || !beans.containsSingleton("dataSource") || beans.getSingleton("dataSource")!=source
                || beans.containsSingleton("codReviewEvidence")
                || (registered.length!=0 && (registered.length!=1 || beans.getSingleton("freshCodReviewCoverage")!=this))
                || beans.getBeanNamesForType(JdbcCodReviewEvidence.class,true,false).length!=0)
            throw new Unavailable();
        if (registered.length==0) beans.registerSingleton("freshCodReviewCoverage",this);
        beans.registerSingleton("codReviewEvidence",store);
    }

    boolean owns(DataSource db, JdbcCodReviewEvidence candidate) {
        return source==db && store==candidate;
    }

    @Override public void bind(Object resource, UUID organization, UUID shipment, UUID obligation) {
        var holder=transactions.current();
        try {
            if (resource!=holder || !this.organization.equals(organization)) throw new Unavailable();
            var claim=new Issued(holder,Thread.currentThread(),new JdbcCodReviewEvidence.Scope(organization,shipment,obligation));
            synchronized(this) {
                if (issued!=null || committed!=null || uncertain) throw new Unavailable();
                issued=claim;
            }
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCompletion(int status) {
                    synchronized(FreshCodReviewCoverage.this) {
                        issued=null;
                        if (status==STATUS_UNKNOWN) uncertain=true;
                    }
                }
            });
            var captured=original(holder,claim.scope());
            store.bindFresh(claim.scope());
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (readOnly || !captured.equals(original(holder,claim.scope()))) throw new Unavailable();
                }
                @Override public void afterCommit() {
                    synchronized(FreshCodReviewCoverage.this) {
                        committed=new Committed(claim.scope(),captured);
                    }
                }
            });
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private JdbcCodReviewEvidence.Document original(Object resource, JdbcCodReviewEvidence.Scope scope) {
        Issued claim;
        synchronized(this) { claim=issued; }
        if (claim==null || resource!=claim.holder() || resource!=transactions.current()
                || claim.thread()!=Thread.currentThread() || !claim.scope().equals(scope)) throw new Unavailable();
        return document(resource,scope,null);
    }

    /** Rebind only the committed Booking document. No live access or connection
     * crosses the Booking boundary. This is not a CONTROL or BALANCE result. */
    public void requireCommitted(Object resource, UUID shipment, UUID obligation) {
        var holder=transactions.current();
        try {
            var connection=holder.getConnection();
            var owner=Thread.currentThread();
            var scope=new JdbcCodReviewEvidence.Scope(organization,shipment,obligation);
            Committed basis;
            synchronized(this) { basis=uncertain || issued!=null ? null : committed; }
            if (resource!=holder || basis==null || !basis.scope().equals(scope)) throw new Unavailable();
            Runnable check=()->{
                if (owner!=Thread.currentThread() || holder!=transactions.current()
                        || connection!=holder.getConnection() || !basis.origin().equals(document(holder,scope,basis.origin().digest())))
                    throw new Unavailable();
            };
            check.run();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) { check.run(); }
            });
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private JdbcCodReviewEvidence.Document document(Object resource, JdbcCodReviewEvidence.Scope scope,String committedDigest) {
        // V91's deferred owning guard proves the original Booking/Quote, complete
        // Parcel set and V69/V71 sources. This adapter reads only Finance facts.
        var rows=jdbc.query("""
            SELECT o.booking_operation_key,o.quote_id,o.revision,o.amount_vnd,f.id,f.amount_vnd
            FROM finance.cod_obligation o JOIN finance.pilot_shipping_obligation f
              ON f.shipment_id=o.shipment_id AND f.organization_id=o.organization_id AND f.quote_id=o.quote_id
            WHERE o.id=? AND o.organization_id=? AND o.shipment_id=? AND o.environment='TEST'
              AND o.revision=1 AND o.policy_version='BUSINESS_COD_CASH_V1' AND o.currency='VND'
              AND f.owner_type='BUSINESS' AND f.currency='VND' AND f.state='UNPAID'
              AND f.payer='SENDER' AND f.method='CASH_ON_HANDOVER' AND f.policy_version='BR13-BUSINESS-LOCAL-01'
              AND o.xmin=f.xmin
              AND CASE WHEN ? THEN o.xmin=pg_current_xact_id()::xid
                       ELSE EXISTS (SELECT FROM finance.cod_review_evidence e
                           WHERE e.organization_id=o.organization_id AND e.obligation_id=o.id
                             AND e.shipment_id=o.shipment_id AND e.kind='COVERAGE' AND e.revision=1
                             AND e.environment='TEST' AND e.policy_version='DEC-19'
                             AND e.source_id=o.booking_operation_key AND e.source_version=1
                             AND e.source_digest=decode(?,'hex') AND e.xmin=o.xmin
                             AND e.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid) END
              AND current_database() ~ '^argopost_admin_uat_[a-f0-9]{12}$'
              AND current_user ~ '^runtime_[a-f0-9]{32}$'
              AND identity.local_staff_environment_matches('TEST')
            """,(r,n)-> {
                UUID key=r.getObject(1,UUID.class);
                String canonical=String.join("/","FIN-E-EVIDENCE-TEST-1","DEC-19","TEST",scope.organization().toString(),
                        scope.shipment().toString(),scope.obligation().toString(),key.toString(),r.getString(2),
                        Long.toString(r.getLong(3)),Long.toString(r.getLong(4)),r.getString(5),Long.toString(r.getLong(6)));
                return new JdbcCodReviewEvidence.Document(key,1,digest(canonical));
            },scope.obligation(),scope.organization(),scope.shipment(),committedDigest==null,committedDigest);
        if (rows.size()!=1 || resource!=transactions.current()) throw new Unavailable();
        return rows.getFirst();
    }

    private static String digest(String original) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(original.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
