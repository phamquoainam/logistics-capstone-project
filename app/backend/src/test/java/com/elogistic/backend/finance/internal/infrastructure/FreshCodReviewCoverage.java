package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodCaseAccess;
import com.elogistic.backend.finance.api.CodCaseAccess.Assignment;
import com.elogistic.backend.finance.api.CodCaseAccess.Binding;
import com.elogistic.backend.finance.api.CodControlRevisions;
import com.elogistic.backend.finance.api.CodControlRevisions.Command;
import com.elogistic.backend.finance.internal.infrastructure.JdbcCodReviewEvidence.*;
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

/** Fresh isolated TEST Bookings. Attests source coverage, never a clear control
 * or a freight balance. No default bean, HTTP, grants or reviewer impersonation. */
public final class FreshCodReviewCoverage implements JdbcBusinessCodBookings.FreshCoverage {
    private record Issued(ConnectionHolder holder, Thread thread, JdbcCodReviewEvidence.Scope scope) {}
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final UUID organization;
    private final ReconciliationReadTransaction transactions;
    private final JdbcCodReviewEvidence store;
    private Issued issued;
    private record Committed(JdbcCodReviewEvidence.Scope scope, JdbcCodReviewEvidence.Document origin,
                             java.util.Set<UUID> parcels) {}
    private final java.util.Map<UUID,Committed> committed=new java.util.LinkedHashMap<>();
    private BatchOpeningRegister register;
    private final int maxBookings;
    private boolean uncertain;

    public FreshCodReviewCoverage(DataSource source, UUID organization) {
        this(source,organization,1);
    }

    public FreshCodReviewCoverage(DataSource source, UUID organization, int maxBookings) {
        if(maxBookings<1) throw new Unavailable();
        this.maxBookings=maxBookings;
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
                if(resource!=transactions.current() || !(TransactionSynchronizationManager.getResource(
                        FreshCodReviewCoverage.this) instanceof Review proof)
                        || !proof.scope().organization().equals(binding.scopeId())
                        || !proof.document().id().equals(document) || proof.document().version()!=version)
                    throw new Unavailable();
                // The store already holds the organization lock. The supporting
                // count and shift-close receipts are immutable after commit.
                requireCash(proof);
                return proof;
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
        // The historical probe only accepts its original two-parcel cohort.
        if(maxBookings!=1)throw new Unavailable();
        bind(resource,organization,shipment,obligation,java.util.Set.of());
    }

    @Override public void bindBooking(Object resource,UUID organization,
            com.elogistic.backend.finance.api.CourierCodCollections.Terms terms) {
        var parcels=java.util.Set.copyOf(terms.bookedParcelIds());
        if(parcels.isEmpty() || parcels.size()!=terms.bookedParcelIds().size())throw new Unavailable();
        bind(resource,organization,terms.shipmentId(),terms.obligation().id(),parcels);
    }

    private void bind(Object resource,UUID organization,UUID shipment,UUID obligation,java.util.Set<UUID> parcels) {
        var holder=transactions.current();
        try {
            if (resource!=holder || !this.organization.equals(organization)) throw new Unavailable();
            var claim=new Issued(holder,Thread.currentThread(),new JdbcCodReviewEvidence.Scope(organization,shipment,obligation));
            synchronized(this) {
                if (issued!=null || committed.size()>=maxBookings || committed.containsKey(obligation)
                        || uncertain) throw new Unavailable();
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
                        committed.put(obligation,new Committed(claim.scope(),captured,parcels));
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
        committedBooking(resource,shipment,obligation);
    }

    private Committed committedBooking(Object resource,UUID shipment,UUID obligation) {
        var holder=transactions.current();
        try {
            var connection=holder.getConnection();
            var owner=Thread.currentThread();
            var scope=new JdbcCodReviewEvidence.Scope(organization,shipment,obligation);
            Committed basis;
            synchronized(this) { basis=uncertain || issued!=null ? null : committed.get(obligation); }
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
            return basis;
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

    /** Immutable TEST observation, not a permission or an outstanding-balance attestation. */
    public record CommittedRemittance(UUID organization,UUID shipment,UUID obligation,UUID collection,
            UUID courier,UUID cashier,UUID manager,UUID station,UUID request,UUID countReceipt,UUID shift,
            UUID freight,long collectedVnd,long bookedFreightVnd,java.time.Instant closedAt) {
        @Override public String toString(){return "CommittedRemittance[redacted]";}
    }

    /** BL-501 only. Read the original issuer, never reconstruct coverage after a restart. */
    public boolean batchConfigured() { return maxBookings==3; }

    public synchronized void openRegister(java.nio.file.Path input) throws java.io.IOException {
        if(!batchConfigured() || register!=null || issued!=null || uncertain || !committed.isEmpty())
            throw new Unavailable();
        register=BatchOpeningRegister.open(jdbc,organization,input);
    }

    public synchronized java.util.List<ReviewedSources> reviewRegister(
            java.util.List<CommittedRemittance> counted,java.time.LocalDate day) {
        if(register==null || uncertain || issued!=null || committed.size()!=3)throw new Unavailable();
        var origins=new java.util.LinkedHashMap<UUID,String>();
        committed.forEach((id,item)->origins.put(id,item.origin().digest()));
        return register.review(jdbc,counted,day,origins);
    }

    public java.util.Map<UUID,UUID> originalBatch() {
        var holder=transactions.current();
        java.util.List<Committed> entries;
        synchronized(this) {
            if(maxBookings!=3 || uncertain || issued!=null || committed.size()!=3)throw new Unavailable();
            entries=java.util.List.copyOf(committed.values());
        }
        var orders=new java.util.HashMap<UUID,UUID>();
        var parcels=new java.util.HashSet<UUID>();
        for(var item:entries) {
            var scope=item.scope();
            if(item.parcels().size()!=2 || orders.put(scope.shipment(),scope.obligation())!=null)
                throw new Unavailable();
            parcels.addAll(item.parcels());
            requireCommitted(holder,scope.shipment(),scope.obligation());
        }
        if(parcels.size()!=6 || jdbc.queryForObject(
                "SELECT count(*) FROM finance.cod_obligation WHERE organization_id=?",Integer.class,organization)!=3)
            throw new Unavailable();
        return java.util.Map.copyOf(orders);
    }

    /** One real remittance, count receipt and closed shift. No inference about controls or balances. */
    public java.util.List<CommittedRemittance> countedBatch() {
        var items=originalBatch().entrySet().stream().map(e->committedRemittance(e.getKey(),e.getValue())).toList();
        var first=items.getFirst();
        if(items.stream().map(CommittedRemittance::collection).distinct().count()!=3
                || items.stream().anyMatch(i->!i.request().equals(first.request())
                   || !i.countReceipt().equals(first.countReceipt()) || !i.shift().equals(first.shift())
                   || !i.courier().equals(first.courier()) || !i.cashier().equals(first.cashier())
                   || !i.manager().equals(first.manager()) || !i.station().equals(first.station())))
            throw new Unavailable();
        long amount=items.stream().mapToLong(CommittedRemittance::collectedVnd).reduce(0L,Math::addExact);
        if(!Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS (SELECT FROM finance.cod_remittance_request r
              JOIN finance.cod_cashier_shift_revision z ON z.shift_id=r.shift_id AND z.closed
             WHERE r.id=? AND r.shift_id=? AND r.item_count=3 AND z.item_count=3
               AND z.pending_count=0 AND z.discrepancy_count=0
               AND z.due_vnd=? AND z.declared_vnd=? AND z.counted_vnd=? AND z.accepted_vnd=?)
            """,Boolean.class,first.request(),first.shift(),amount,amount,amount,amount)))throw new Unavailable();
        return items;
    }

    /** Read the exact original cohort for the next phase. No new source, command or money write. */
    public CommittedRemittance committedRemittance(UUID shipment,UUID obligation) {
        var holder=transactions.current();
        requireCommitted(holder,shipment,obligation);
        var connection=holder.getConnection();var owner=Thread.currentThread();
        var observed=readRemittance(shipment,obligation);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
            @Override public void beforeCommit(boolean readOnly){
                if(owner!=Thread.currentThread() || !transactions.bound(holder,connection)
                        || !observed.equals(readRemittance(shipment,obligation)))throw new Unavailable();
            }
        });
        return observed;
    }

    private CommittedRemittance readRemittance(UUID shipment,UUID obligation) {
        var rows=jdbc.query("""
            SELECT o.organization_id,o.shipment_id,o.id,c.id,c.courier_id,t.cashier_id,a.actor_id,z.station_id,
                   m.id,t.id,z.shift_id,f.id,c.received_vnd,f.amount_vnd,z.recorded_at
              FROM finance.cod_obligation o
              JOIN finance.pilot_shipping_obligation f ON f.organization_id=o.organization_id
                AND f.shipment_id=o.shipment_id AND f.quote_id=o.quote_id
              JOIN finance.cod_collection c ON c.obligation_id=o.id AND c.environment=o.environment
              JOIN finance.cod_remittance_item i ON i.collection_id=c.id AND i.previous_request_id IS NULL
              JOIN finance.cod_remittance_request m ON m.id=i.request_id AND m.courier_id=c.courier_id
              JOIN finance.cod_count_receipt t ON t.request_id=m.id AND t.environment=m.environment
              JOIN finance.cod_count_item k ON k.request_id=m.id AND k.collection_id=c.id
              JOIN finance.cod_shift_close_item x ON x.request_id=m.id AND x.collection_id=c.id
                AND x.count_receipt_id=t.id AND x.shift_id=m.shift_id AND x.holder='CASHIER'
              JOIN finance.cod_cashier_shift_revision z ON z.shift_id=x.shift_id AND z.revision=x.close_version
                AND z.closed AND z.cashier_id=t.cashier_id AND z.environment=t.environment
              JOIN finance.cod_cashier_shift_revision a ON a.shift_id=z.shift_id AND a.revision=1
             WHERE o.organization_id=? AND o.shipment_id=? AND o.id=? AND o.environment='TEST'
               AND c.received_vnd=o.amount_vnd AND i.declared_vnd=o.amount_vnd AND i.due_vnd=o.amount_vnd
               AND k.counted_vnd=o.amount_vnd AND k.accepted_vnd=o.amount_vnd AND k.discrepancy_id IS NULL
               AND k.outstanding_vnd=0 AND k.excess_vnd=0 AND c.cash_confirmed AND c.method='SIMULATED_CASH'
               AND c.collected_at<=m.recorded_at AND m.recorded_at<=t.recorded_at AND t.recorded_at<=z.recorded_at
               AND c.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
               AND m.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
               AND t.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
               AND z.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
            """,(r,n)->new CommittedRemittance(r.getObject(1,UUID.class),r.getObject(2,UUID.class),
                r.getObject(3,UUID.class),r.getObject(4,UUID.class),r.getObject(5,UUID.class),
                r.getObject(6,UUID.class),r.getObject(7,UUID.class),r.getObject(8,UUID.class),
                r.getObject(9,UUID.class),r.getObject(10,UUID.class),r.getObject(11,UUID.class),
                r.getObject(12,UUID.class),r.getLong(13),r.getLong(14),r.getTimestamp(15).toInstant()),
            organization,shipment,obligation);
        if(rows.size()!=1)throw new Unavailable();
        requireParcelSet(obligation,rows.getFirst().collection());
        return rows.getFirst();
    }

    private void requireParcelSet(UUID obligation,UUID collection) {
        Committed basis;
        synchronized(this){basis=uncertain || issued!=null?null:committed.get(obligation);}
        if(basis==null)throw new Unavailable();
        var rows=jdbc.queryForList("SELECT parcel_id FROM finance.cod_collection_item WHERE collection_id=?",
                UUID.class,collection);
        requireMatchingParcels(basis.parcels(),rows);
    }

    void requireMatchingParcels(java.util.Set<UUID> booked,java.util.List<UUID> rows) {
        if(rows.stream().anyMatch(Objects::isNull))throw new Unavailable();
        var actual=java.util.Set.copyOf(rows);
        // Only the historical single-booking probe has no captured parcel IDs.
        if(actual.size()!=rows.size() || (booked.isEmpty() ? maxBookings!=1 || actual.size()!=2 : !booked.equals(actual)))
            throw new Unavailable();
    }

    /** TEST composition references, never HTTP inputs or a claim of source completeness. */
    public record DocumentReference(UUID id,long version,String digest) {
        Document value(){return new Document(id,version,digest);}
        @Override public String toString(){return "DocumentReference[redacted]";}
    }
    public record ControlsFile(DocumentReference document,boolean disputed,boolean held,boolean restricted) {
        Controls value(){return new Controls(disputed,held,restricted);}
        @Override public String toString(){return "ControlsFile[redacted]";}
    }
    public record BalanceFile(DocumentReference document,long charge,long paid,long deducted) {
        Balance value(){return new Balance(charge,paid,deducted);}
        @Override public String toString(){return "BalanceFile[redacted]";}
    }
    public record ReviewedSources(UUID shipment,UUID obligation,java.time.LocalDate day,java.time.Instant until,
            DocumentReference restrictionsAndDisputes,DocumentReference paymentsAndAdjustments,
            DocumentReference deductions,ControlsFile shipmentControls,ControlsFile organizationControls,
            BalanceFile balance) {
        @Override public String toString(){return "ReviewedSources[redacted]";}
    }

    /**
     * Original-fixture bridge for already independently reviewed Finance files.
     * The owner supplies provenance and separate results; this method does not
     * derive CLEAR or a balance from Booking, receipts, missing rows or a body.
     * It exposes no private Main DTO and issues no duty, grant or command.
     */
    public void installReviewedWorkflow(org.springframework.context.ConfigurableApplicationContext host,
            ReviewedSources files,java.util.Map<Binding,Assignment> selected,
            ReviewedFreightCharges.Participants people,ReviewedFreightCharges.PayoutReview identity) {
        installReviewedWorkflow(host,java.util.List.of(new CaseFile(files,selected,people)),identity);
    }

    public record CaseFile(ReviewedSources files,java.util.Map<Binding,Assignment> selected,
                           ReviewedFreightCharges.Participants people) {
        public CaseFile { selected=java.util.Map.copyOf(selected); }
        @Override public String toString(){return "CaseFile[redacted]";}
    }

    /** BL-501 host, before refresh. Accept independently verified files only. Never select a
     * held Shipment here or re-use one Shipment's control decision for the Organization. */
    public void installReviewedBatch(org.springframework.context.ConfigurableApplicationContext host,
            java.util.List<CaseFile> cases, ReviewedFreightCharges.PayoutReview identity) {
        if(maxBookings!=3 || cases==null || cases.size()!=3 || identity==null || host==null
                || host.isActive() || host.getBeanFactory().getSingleton("dataSource")!=source
                || host.getBeanFactory().getSingleton("freshCodReviewCoverage")!=this
                || Boolean.getBoolean("test.e.business-clock") || !SettlementTestConfiguration.enabled(host.getEnvironment()))
            throw new Unavailable();
        var verified=java.util.List.copyOf(cases);
        var roster=new java.util.HashMap<UUID,ReviewedFreightCharges.Participants>();
        int holds=0;
        for(var entry:verified) {
            if(entry.files()==null || entry.people()==null)throw new Unavailable();
            var files=entry.files();
            lookup(files,entry.selected(),entry.people());
            var org=files.organizationControls();
            var own=files.shipmentControls();
            if(org.held() || org.disputed() || org.restricted() || own.disputed() || own.restricted()
                    || roster.put(files.shipment(),entry.people())!=null)throw new Unavailable();
            if(own.held())holds++;
        }
        if(holds!=1 || TransactionSynchronizationManager.isActualTransactionActive())throw new Unavailable();
        var tx=new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.support.JdbcTransactionManager(source));
        tx.executeWithoutResult(status->{
            var counted=countedBatch();
            var anchor=verified.getFirst().files();
            var day=anchor.day();
            var cutoff=new com.elogistic.backend.finance.internal.domain.CodReconciliationDay(
                    day,SettlementTestConfiguration.ZONE).cutoff();
            if(!anchor.until().isAfter(cutoff))throw new Unavailable();
            // Keep the pre-cutoff preview available. The owning close command checks midnight.
            if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT clock_timestamp()<?",Boolean.class,
                    java.sql.Timestamp.from(anchor.until()))))throw new Unavailable();
            if(Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT to_regclass('finance.e_test_business_clock') IS NOT NULL",Boolean.class)))
                EFinanceBusinessClockPostgresCases.requireBatchPreview(jdbc,organization,day);
            for(var item:counted) {
                var people=roster.get(item.shipment());
                if(people==null || !day.equals(item.closedAt().atZone(SettlementTestConfiguration.ZONE).toLocalDate())
                        || !item.courier().equals(people.collector()) || !item.courier().equals(people.submitter())
                        || !item.cashier().equals(people.cashier()))throw new Unavailable();
            }
        });
        installFiles(host,verified,identity);
        ReviewedFreightCharges.installCommittedBalances(host,roster,identity);
    }

    public void installReviewedWorkflow(org.springframework.context.ConfigurableApplicationContext host,
            java.util.List<CaseFile> cases,ReviewedFreightCharges.PayoutReview identity) {
        if(maxBookings==3)installReviewedBatch(host,cases,identity);
        else installFiles(host,cases,identity);
    }

    void installFiles(org.springframework.context.ConfigurableApplicationContext host,
            java.util.List<CaseFile> cases,ReviewedFreightCharges.PayoutReview identity) {
        var beans=host.getBeanFactory();
        if(cases.isEmpty() || identity==null || host.isActive() || beans.getSingleton("dataSource")!=source
                || beans.getBeanNamesForType(com.elogistic.backend.finance.api.CodReviewRecords.class,true,false).length!=0
                || beans.getBeanNamesForType(CodControlRevisions.class,true,false).length!=0)
            throw new Unavailable();
        var documents=new java.util.HashMap<UUID,java.util.function.Function<Command,Dossier>>();
        var controls=new java.util.HashSet<UUID>();
        var obligations=new java.util.HashSet<UUID>();
        var anchor=cases.getFirst().files();
        for(var entry:cases){
            var files=entry.files();
            var lookup=lookup(files,entry.selected(),entry.people());
            var controlId=files.shipmentControls().document().id();
            if(!files.organizationControls().equals(anchor.organizationControls()) || !files.day().equals(anchor.day())
                    || !files.until().equals(anchor.until()) || !obligations.add(files.obligation())
                    || documents.put(controlId,lookup)!=null || documents.put(files.balance().document().id(),lookup)!=null)
                throw new Unavailable();
            controls.add(controlId);
        }
        var source=documents.get(anchor.shipmentControls().document().id());
        installReviewWorkflow(host,command->documents.getOrDefault(command.evidence(),ignored->null).apply(command),identity);
        installControlWorkflow(host,command->controls.contains(command.evidence())?
                documents.get(command.evidence()).apply(command):null,command->{
            var ref=anchor.organizationControls().document();
            if(!command.evidence().equals(ref.id()) || command.evidenceVersion()!=ref.version()) return null;
            var proof=anchor.shipmentControls().document();
            var original=source.apply(new Command(command.binding(),proof.id(),proof.version()));
            return original==null?null:new OrganizationDossier(original,ref.value(),anchor.organizationControls().value(),0);
        },identity);
    }

    private java.util.function.Function<Command,Dossier> lookup(ReviewedSources files,
            java.util.Map<Binding,Assignment> assignments,ReviewedFreightCharges.Participants people) {
        Committed basis;
        synchronized(this){basis=uncertain || issued!=null || files==null?null:committed.get(files.obligation());}
        if(files==null || people==null || basis==null || assignments.isEmpty()
                || !organization.equals(people.organization())
                || !people.controlReviewer().equals(people.balanceReviewer())
                || !files.shipment().equals(basis.scope().shipment())
                || !files.obligation().equals(basis.scope().obligation())
                || files.day()==null || files.until()==null
                || files.restrictionsAndDisputes()==null || files.paymentsAndAdjustments()==null
                || files.deductions()==null || files.shipmentControls()==null || files.organizationControls()==null
                || files.balance()==null)throw new Unavailable();
        var refs=java.util.List.of(files.restrictionsAndDisputes(),files.paymentsAndAdjustments(),files.deductions(),
                files.shipmentControls().document(),files.organizationControls().document(),files.balance().document());
        var documents=refs.stream().map(DocumentReference::value).toList();
        if(documents.stream().map(Document::id).distinct().count()!=documents.size()
                || documents.stream().anyMatch(d->d.id().equals(basis.origin().id())
                    || d.digest().equals(basis.origin().digest())))throw new Unavailable();
        files.balance().value();
        var first=assignments.keySet().iterator().next();
        for(var entry:assignments.entrySet()){
            var b=entry.getKey();var a=entry.getValue();
            if(!b.equals(a.binding()) || b.action()!=CodCaseAccess.Action.COD_CONTROL_RECORD
                    || !b.scopeId().equals(organization) || !b.caseId().equals(first.caseId())
                    || b.revision()!=first.revision() || !a.actorId().equals(people.controlReviewer()))
                throw new SecurityException();
        }
        // The immutable source references are shared across separate finite
        // record/recovery admissions. Keys and operations remain distinct.
        return command->{
            var assigned=assignments.get(command.binding());
            if(assigned==null)return null;
            var control=files.shipmentControls();
            var kind=command.evidence().equals(control.document().id())?Kind.CONTROL:Kind.BALANCE;
            var document=kind==Kind.CONTROL?control.document():files.balance().document();
            if(!command.evidence().equals(document.id()) || command.evidenceVersion()!=document.version())return null;
            var review=new Review(basis.scope(),basis.origin(),document.value(),files.day(),
                    people.controlReviewer(),kind==Kind.CONTROL?1:2,0,kind,files.until(),
                    kind==Kind.CONTROL?control.value():null,kind==Kind.BALANCE?files.balance().value():null,
                    new Roster(people.collector(),people.submitter(),people.cashier(),people.closer(),
                            people.deductionApprover(),people.payer()));
            return new Dossier(assigned,review,files.restrictionsAndDisputes().value(),
                    files.paymentsAndAdjustments().value(),files.deductions().value(),people);
        };
    }

    /** Only the internal Finance reviewer supplies these versioned history documents.
     * Never populated by HTTP, Booking, missing rows or the cashier. */
    record Dossier(Assignment assigned, Review review, Document restrictionsAndDisputes,
                   Document paymentsAndAdjustments, Document deductions,
                   ReviewedFreightCharges.Participants people) {
        Dossier {
            if (assigned==null || review==null || people==null || restrictionsAndDisputes==null
                    || paymentsAndAdjustments==null || deductions==null) throw new Unavailable();
            var duty=assigned.binding();
            if (people.assignmentId()==null || people.version()<1
                    || duty.action()!=CodCaseAccess.Action.COD_CONTROL_RECORD
                    || review.coverage().id().equals(review.document().id())
                    || review.coverage().digest().equals(review.document().digest())) throw new Unavailable();
            var roles=review.roster();
            if (!duty.scopeId().equals(review.scope().organization()) || !people.organization().equals(duty.scopeId())
                    || !assigned.actorId().equals(review.reviewer()) || !assigned.actorId().equals(people.controlReviewer())
                    || !assigned.actorId().equals(people.balanceReviewer()) || roles.actors().contains(assigned.actorId())
                    || !roles.equals(new Roster(people.collector(),people.submitter(),people.cashier(),
                            people.closer(),people.deductionApprover(),people.payer()))) throw new SecurityException();
        }

        // Bind the immutable result to all the reviewed originals, including their versions.
        Review sealed() {
            var refs=new StringBuilder("FIN-E-EVIDENCE-TEST-1/");
            for(var doc:java.util.List.of(review.coverage(),review.document(),restrictionsAndDisputes,
                    paymentsAndAdjustments,deductions))
                refs.append(doc.id()).append('/').append(doc.version()).append('/').append(doc.digest()).append('/');
            var s=review.scope();
            var r=review.roster();
            var c=review.controls();
            var a=review.balance();
            for(var value:java.util.List.of(s.organization(),s.shipment(),s.obligation(),review.day(),review.reviewer(),
                    review.previous(),review.controlPrior(),review.kind(),r.collector(),r.submitter(),r.cashier(),
                    r.closer(),r.approver(),r.payer(),people.assignmentId(),people.version(),
                    assigned.binding().caseId(),assigned.binding().revision())) refs.append(value).append('/');
            if(c!=null)refs.append(c.disputed()).append('/').append(c.held()).append('/').append(c.restricted());
            if(a!=null)refs.append(a.charge()).append('/').append(a.paid()).append('/').append(a.deducted());
            refs.append('/').append(review.until());
            var doc=new Document(review.document().id(),review.document().version(),digest(refs.toString()));
            return new Review(s,review.coverage(),doc,review.day(),review.reviewer(),review.previous(),
                    review.controlPrior(),review.kind(),review.until(),c,a,r);
        }
        @Override public String toString(){return "Dossier[redacted]";}
    }

    /** A separate reviewed result for the Organization. A Shipment clearance
     * cannot stand in for this document. The same finite reviewer must own both. */
    record OrganizationDossier(Dossier shipment, Document document, Controls controls, long previous) {
        OrganizationDossier {
            if(shipment==null || document==null || controls==null || previous<0
                    || shipment.review().kind()!=Kind.CONTROL
                    || document.id().equals(shipment.review().document().id())
                    || document.digest().equals(shipment.review().document().digest()))
                throw new Unavailable();
        }
        @Override public String toString(){return "OrganizationDossier[redacted]";}
    }

    CodControlRevisions.Receipt organizationControl(CodCaseAccess access, Command command,
            OrganizationDossier file,ReviewedFreightCharges.PayoutReview identity) {
        if(file==null)throw new Unavailable();
        var original=file.shipment();
        return withReview(access,command,original,identity,file.document(),()->{
            var writer=new JdbcControlRevisions(source,"TEST",(resource,requested)->{
                if(!command.equals(requested))throw new Unavailable();
                // Re-read the independently committed Shipment review; it supplies
                // current participant identities, not the Organization outcome.
                var metadata=new Command(requested.binding(),original.review().document().id(),
                        original.review().document().version());
                var bound=store.lock(resource,metadata);
                var result=file.controls();
                return new JdbcControlRevisions.Decision(bound.organization(),bound.caseId(),bound.caseRevision(),
                        bound.reviewer(),file.document().id(),file.document().version(),java.util.Optional.empty(),
                        file.previous(),bound.validUntil(),result.disputed(),result.held(),result.restricted(),
                        bound.participants());
            });
            return command.binding().operation()==CodCaseAccess.Operation.RECEIPT
                    ?writer.receipt(access,command):writer.record(access,command);
        });
    }


    /** Bind only the owning internal dossier readers. The existing control
     * endpoint consumes an already published review; it cannot publish CONTROL
     * or BALANCE metadata. HTTP supplies references, never flags or amounts. */
    void installControlWorkflow(org.springframework.context.ConfigurableApplicationContext host,
            java.util.function.Function<Command,Dossier> shipments,
            java.util.function.Function<Command,OrganizationDossier> organizations,
            ReviewedFreightCharges.PayoutReview identity) {
        var beans=host.getBeanFactory();
        if(host.isActive() || beans.getSingleton("dataSource")!=source
                || beans.getBeanNamesForType(CodControlRevisions.class,true,false).length!=0
                || shipments==null || organizations==null || identity==null)throw new Unavailable();
        beans.registerSingleton("reviewedEControls",new CodControlRevisions(){
            public CodControlRevisions.Receipt record(CodCaseAccess access,Command command){
                return perform(access,command,false);
            }
            public CodControlRevisions.Receipt receipt(CodCaseAccess access,Command command){
                return perform(access,command,true);
            }
            private CodControlRevisions.Receipt perform(CodCaseAccess access,Command command,boolean recovery){
                var holder=transactions.current();
                try{
                    if((command.binding().operation()==CodCaseAccess.Operation.RECEIPT)!=recovery
                            || access.requireCurrent(holder,command.binding())==null)throw new SecurityException();
                    var shipment=shipments.apply(command);
                    var organization=organizations.apply(command);
                    if((shipment==null)==(organization==null))throw new Unavailable();
                    if(organization!=null)return organizationControl(access,command,organization,identity);
                    return control(access,command,shipment,identity);
                }catch(RuntimeException | Error failure){holder.setRollbackOnly();throw failure;}
            }
        });
    }


    /** FIN-E-REVIEW-INGRESS-TEST-1. The owner resolves the exact reviewed dossier;
     * the receipt branch calls only the explicitly non-appending lookup. */
    void installReviewWorkflow(org.springframework.context.ConfigurableApplicationContext host,
            java.util.function.Function<Command,Dossier> dossiers,ReviewedFreightCharges.PayoutReview identity) {
        var beans=host.getBeanFactory();
        if(host.isActive() || beans.getSingleton("dataSource")!=source || dossiers==null || identity==null
                || beans.getBeanNamesForType(com.elogistic.backend.finance.api.CodReviewRecords.class,true,false).length!=0)
            throw new Unavailable();
        beans.registerSingleton("reviewedEMetadata",new com.elogistic.backend.finance.api.CodReviewRecords(){
            public Receipt record(CodCaseAccess access,Command command){return execute(access,command,false);}
            public Receipt receipt(CodCaseAccess access,Command command){return execute(access,command,true);}
            private Receipt execute(CodCaseAccess access,Command command,boolean recovery){
                var holder=transactions.current();
                try{
                    if(command.binding().operation()!=(recovery?CodCaseAccess.Operation.RECEIPT:CodCaseAccess.Operation.CONFIRM)
                            || access.requireCurrent(holder,command.binding())==null)throw new SecurityException();
                    var file=dossiers.apply(command);
                    if(file==null || file.review().kind()==Kind.REVOKE)throw new Unavailable();
                    var result=withReview(access,command,file,identity,()->recovery
                        ?store.receipt(access,command):store.record(access,command));
                    return new Receipt(result.id(),result.revision());
                }catch(RuntimeException | Error failure){holder.setRollbackOnly();throw failure;}
            }
        });
    }

    /** No second transaction. The owner supplies a locked dossier for this invocation only. */
    JdbcCodReviewEvidence.Receipt record(CodCaseAccess access, Command command, Dossier file,
                                         ReviewedFreightCharges.PayoutReview identity) {
        return withReview(access,command,file,identity,()->store.record(access,command));
    }

    CodControlRevisions.Receipt control(CodCaseAccess access, Command command, Dossier file,
                                        ReviewedFreightCharges.PayoutReview identity) {
        var controls=new JdbcControlRevisions(source,"TEST",store);
        return withReview(access,command,file,identity,()->command.binding().operation()==CodCaseAccess.Operation.RECEIPT
                ?controls.receipt(access,command):controls.record(access,command));
    }

    private <T> T withReview(CodCaseAccess access, Command command, Dossier file,
                             ReviewedFreightCharges.PayoutReview identity,java.util.function.Supplier<T> work) {
        return withReview(access,command,file,identity,file==null?null:file.review().document(),work);
    }

    private <T> T withReview(CodCaseAccess access, Command command, Dossier file,
            ReviewedFreightCharges.PayoutReview identity,Document reference,java.util.function.Supplier<T> work) {
        var holder=transactions.current();
        try {
            var b=command.binding();
            if(file==null || reference==null || identity==null || TransactionSynchronizationManager.hasResource(this)
                    || !transactions.bound(holder,holder.getConnection()))throw new Unavailable();
            if(!file.assigned().binding().equals(b) || !file.assigned().equals(access.requireCurrent(holder,b)))
                throw new SecurityException();
            var proof=file.sealed();
            if(register!=null && b.operation()==CodCaseAccess.Operation.CONFIRM){
                register.checkHistory(jdbc);
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
                    @Override public void beforeCommit(boolean readOnly){register.checkHistory(jdbc);}
                });
            }
            var scope=proof.scope();
            var basis=committedBooking(holder,scope.shipment(),scope.obligation());
            if(!basis.origin().equals(proof.coverage()) || !scope.organization().equals(organization)
                    || !reference.id().equals(command.evidence())
                    || reference.version()!=command.evidenceVersion()) throw new Unavailable();
            identity.requireCurrent(holder,file.people(),java.util.Optional.empty());
            TransactionSynchronizationManager.bindResource(this,proof);
            try { return work.get(); }
            finally { TransactionSynchronizationManager.unbindResource(this); }
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    // The signed reviewer cannot choose different cash participants. Match the
    // immutable, committed FIN-02/03 receipts under the same organization lock.
    private void requireCash(Review proof) {
        var s=proof.scope();
        var r=proof.roster();
        var cutoff=new com.elogistic.backend.finance.internal.domain.CodReconciliationDay(
                proof.day(),SettlementTestConfiguration.ZONE).cutoff();
        var receipts=jdbc.queryForList("""
            SELECT c.id FROM finance.cod_obligation o
            JOIN finance.cod_collection c ON c.obligation_id=o.id AND c.environment=o.environment
            JOIN finance.cod_remittance_item i ON i.collection_id=c.id AND i.previous_request_id IS NULL
            JOIN finance.cod_remittance_request m ON m.id=i.request_id AND m.environment=c.environment
            JOIN finance.cod_count_receipt t ON t.request_id=m.id AND t.environment=m.environment
            JOIN finance.cod_count_item k ON k.request_id=m.id AND k.collection_id=c.id
            JOIN finance.cod_shift_close_item x ON x.request_id=m.id AND x.collection_id=c.id
                AND x.shift_id=m.shift_id AND x.count_receipt_id=t.id AND x.holder='CASHIER'
            JOIN finance.cod_cashier_shift_revision z ON z.shift_id=x.shift_id AND z.revision=x.close_version
                AND z.closed AND z.cashier_id=t.cashier_id AND z.environment=t.environment
            WHERE o.organization_id=? AND o.shipment_id=? AND o.id=? AND o.environment='TEST'
              AND c.courier_id=? AND m.courier_id=c.courier_id AND m.courier_id=? AND t.cashier_id=?
              AND c.received_vnd=o.amount_vnd AND i.declared_vnd=o.amount_vnd AND i.due_vnd=o.amount_vnd
              AND k.counted_vnd=o.amount_vnd AND k.accepted_vnd=o.amount_vnd AND k.discrepancy_id IS NULL
              AND k.outstanding_vnd=0 AND k.excess_vnd=0
              AND c.collected_at<=m.recorded_at AND m.recorded_at<=t.recorded_at AND t.recorded_at<=z.recorded_at
              AND z.recorded_at<? AND z.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
              AND c.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
              AND m.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
              AND t.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
            """,UUID.class,s.organization(),s.shipment(),s.obligation(),r.collector(),r.submitter(),
                r.cashier(),java.sql.Timestamp.from(cutoff));
        if(receipts.size()!=1)throw new Unavailable();
        requireParcelSet(s.obligation(),receipts.getFirst());
    }

    static String digest(String original) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(original.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
