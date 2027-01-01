package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodBeneficiaryScope;
import com.elogistic.backend.finance.api.CodCaseAccess.Binding;
import com.elogistic.backend.finance.api.CodControlRevisions.Command;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable;
import com.elogistic.backend.finance.internal.infrastructure.JdbcCodReviewEvidence.*;
import com.elogistic.backend.finance.internal.infrastructure.JdbcReviewedFreightCharges.Participants;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Explicit, operator-attested TEST originals. HTTP may supply references only.
 * A missing file never implies a CLEAR decision, a balance, or a duty. */
final class PersistentCodReviews implements JdbcCodReviewEvidence.Source, CodBeneficiaryScope {
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS,DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                    DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .build();
    private final DataSource db;
    private final JdbcTemplate jdbc;
    private final Environment env;
    private final PayoutPlan plan;
    final JdbcCodReviewEvidence store;

    PersistentCodReviews(DataSource db,Environment env,PayoutPlan plan) {
        this.db=db;
        this.jdbc=new JdbcTemplate(db);
        this.jdbc.setQueryTimeout(5);
        this.env=env;
        this.plan=plan;
        this.store=new JdbcCodReviewEvidence(db,"TEST",this);
    }

    @Override public void requireCurrent(Object resource,UUID beneficiary,boolean personal) {
        bound(resource);
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT FROM finance.cod_beneficiary
                WHERE id=? AND kind=? AND ((kind='PERSONAL' AND account_id IS NOT NULL AND organization_id IS NULL)
                 OR (kind='MERCHANT' AND organization_id=id AND account_id IS NULL)))
            """,Boolean.class,beneficiary,personal?"PERSONAL":"MERCHANT"))) throw new SecurityException();
    }

    private void bound(Object resource) {
        if(resource==null || resource!=TransactionSynchronizationManager.getResource(db)
                || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || !"true".equals(env.getProperty("shipping.pilot.unified-cod-enabled"))
                || !"TEST".equals(env.getProperty("shipping.pilot.environment"))
                || !"SANDBOX".equals(env.getProperty("customer.rollout"))) throw new Unavailable();
    }

    @Override public Document booking(Object resource,Scope scope) { return origin(resource,scope,true); }

    private Document origin(Object resource,Scope scope,boolean fresh) {
        bound(resource);
        return jdbc.queryForObject("""
            SELECT o.booking_operation_key,o.quote_id,o.revision,o.amount_vnd,f.id,f.amount_vnd,
                   o.policy_version,b.kind,coalesce(b.account_id,b.organization_id)
              FROM finance.cod_obligation o JOIN finance.cod_beneficiary b ON b.id=o.organization_id
              JOIN finance.pilot_shipping_obligation f ON f.shipment_id=o.shipment_id AND f.quote_id=o.quote_id
             WHERE o.id=? AND o.organization_id=? AND o.shipment_id=? AND o.environment='TEST' AND o.revision=1
               AND o.currency='VND' AND f.currency='VND' AND f.state='UNPAID'
               AND f.payer='SENDER' AND f.method='CASH_ON_HANDOVER'
               AND ((b.kind='MERCHANT' AND b.organization_id=f.organization_id AND f.owner_type='BUSINESS'
                     AND o.policy_version='BUSINESS_COD_CASH_V1' AND f.policy_version='BR13-BUSINESS-LOCAL-01')
                 OR (b.kind='PERSONAL' AND b.account_id=f.owner_id AND f.organization_id IS NULL AND f.owner_type='PERSONAL'
                     AND o.policy_version='PERSONAL_COD_CASH_V1' AND f.policy_version='BR13-LOCAL-PILOT-01'))
               AND o.xmin=f.xmin AND CASE WHEN ? THEN o.xmin=pg_current_xact_id()::xid
                   ELSE EXISTS (SELECT FROM finance.cod_review_evidence e WHERE e.obligation_id=o.id
                       AND e.kind='COVERAGE' AND e.revision=1 AND e.source_id=o.booking_operation_key
                       AND e.xmin=o.xmin AND e.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid) END
               AND current_database() ~ '^argopost_admin_uat_[a-f0-9]{12}$'
               AND current_user ~ '^runtime_[a-f0-9]{32}$' AND identity.local_staff_environment_matches('TEST')
            """,(rs,n)->new Document(rs.getObject(1,UUID.class),1,digest(List.of("DEC-19",scope,
                rs.getString(1),rs.getString(2),rs.getLong(3),rs.getLong(4),rs.getString(5),rs.getLong(6),
                rs.getString(7),rs.getString(8),rs.getString(9)))),scope.obligation(),scope.organization(),scope.shipment(),fresh);
    }

    record Dossier(Scope scope,UUID caseId,long caseRevision,LocalDate day,Instant until,Participants roles,
                   UUID collection,UUID remittance,UUID countReceipt,UUID shift,UUID freight,
                   Document restrictionsAndDisputes,Document paymentsAndAdjustments,Document deductions,
                   Document beneficiaryDocument,Controls beneficiaryControls,long beneficiaryPrior,
                   Document controlDocument,Controls controls,long controlPrior,Document balanceDocument,
                   Balance balance,long coveragePrior) {
        Dossier {
            var docs=new java.util.ArrayList<>(List.of(restrictionsAndDisputes,paymentsAndAdjustments,deductions,
                    beneficiaryDocument,controlDocument));
            if (balanceDocument!=null) docs.add(balanceDocument);
            if (docs.stream().map(Document::id).distinct().count()!=docs.size()
                    || docs.stream().map(Document::digest).distinct().count()!=docs.size()
                    || scope==null || caseId==null || caseRevision<1 || day==null || until==null
                    || collection==null || remittance==null || countReceipt==null || shift==null || freight==null
                    || beneficiaryControls==null || controls==null || coveragePrior<1
                    || (balance==null)!=(balanceDocument==null)
                    || (balance==null)!=(blocked(controls) || blocked(beneficiaryControls))
                    || beneficiaryPrior<0 || controlPrior<0 || roles==null || roles.version()<1
                    || !scope.organization().equals(roles.organization()) || roles.controlReviewer()==null
                    || !roles.controlReviewer().equals(roles.balanceReviewer()) || roles.assignmentId()==null)
                throw new Unavailable();
        }
        private static boolean blocked(Controls c) { return c.held() || c.restricted() || c.disputed(); }
        Roster roster() {
            return new Roster(roles.collector(),roles.submitter(),roles.cashier(),roles.closer(),roles.deductionApprover(),roles.payer());
        }
        @Override public String toString() { return "CodDossier[redacted]"; }
    }

    private List<Dossier> read() {
        try {
            var path=Path.of(env.getRequiredProperty("finance.unified.review-file"));
            if (!path.isAbsolute() || Files.size(path)>2_097_152) throw new Unavailable();
            return List.of(JSON.readValue(Files.readAllBytes(path),Dossier[].class));
        } catch (RuntimeException | java.io.IOException invalid) { throw new Unavailable(); }
    }

    private Dossier original(Object resource,java.util.function.Predicate<Dossier> predicate) {
        bound(resource);
        var originals=read();
        var selected=originals.stream().filter(predicate).toList();
        if (selected.size()!=1) throw new Unavailable();
        var file=selected.getFirst();
        var roles=file.roles();
        requireCurrent(resource,roles.organization(),plan.personal(resource,roles.organization(),roles.controlReviewer(),
                file.roster().actors(),roles.payer(),roles.assignmentId(),roles.version()));
        Runnable check=()->{
            bound(resource);
            if (!originals.equals(read()) || !Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (SELECT FROM finance.cod_obligation o
                        JOIN finance.pilot_shipping_obligation f ON f.shipment_id=o.shipment_id AND f.quote_id=o.quote_id
                        JOIN finance.cod_collection c ON c.obligation_id=o.id AND c.environment=o.environment
                        JOIN finance.cod_remittance_item i ON i.collection_id=c.id
                        JOIN finance.cod_remittance_request m ON m.id=i.request_id AND m.courier_id=c.courier_id
                          AND m.environment=c.environment
                        JOIN finance.cod_count_receipt t ON t.request_id=m.id AND t.environment=m.environment
                        JOIN finance.cod_count_item k ON k.request_id=m.id AND k.collection_id=c.id
                        JOIN finance.cod_shift_close_item x ON x.request_id=m.id AND x.collection_id=c.id
                          AND x.count_receipt_id=t.id AND x.shift_id=m.shift_id
                        JOIN finance.cod_cashier_shift_revision z ON z.shift_id=x.shift_id AND z.revision=x.close_version
                          AND z.closed AND z.cashier_id=t.cashier_id AND z.environment=t.environment
                       WHERE o.id=? AND o.shipment_id=? AND o.organization_id=? AND o.environment='TEST'
                         AND c.id=? AND m.id=? AND t.id=? AND z.shift_id=? AND f.id=?
                         AND c.courier_id=? AND m.courier_id=? AND t.cashier_id=? AND f.amount_vnd=coalesce(?,f.amount_vnd)
                         AND c.received_vnd=o.amount_vnd AND i.due_vnd=o.amount_vnd
                         AND c.cash_confirmed AND c.method='SIMULATED_CASH' AND t.environment='TEST'
                         AND c.collected_at<=m.recorded_at AND m.recorded_at<=t.recorded_at AND t.recorded_at<=z.recorded_at
                         AND z.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                         AND clock_timestamp()<?)
                    """,Boolean.class,file.scope().obligation(),file.scope().shipment(),file.scope().organization(),
                    file.collection(),file.remittance(),file.countReceipt(),file.shift(),file.freight(),
                    roles.collector(),roles.submitter(),roles.cashier(),file.balance()==null?null:file.balance().charge(),
                    java.sql.Timestamp.from(file.until()))))
                throw new Unavailable();
        };
        check.run();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
            @Override public void beforeCommit(boolean readOnly) { if (readOnly) throw new Unavailable(); check.run(); }
        });
        return file;
    }

    private Dossier find(Object resource,Binding binding) {
        return original(resource,d->d.scope().organization().equals(binding.scopeId())
                && d.caseId().equals(binding.caseId()) && d.caseRevision()==binding.revision());
    }

    private static String digest(Object value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(JSON.writeValueAsBytes(value))); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new Unavailable(); }
    }

    @Override public Review verified(Object resource,Binding binding,UUID document,long version) {
        var file=find(resource,binding);
        var current=review(resource,file,document,version);
        if (current.kind()==Kind.BALANCE) {
            var control=file.controlDocument();
            store.lock(resource,new Command(binding,control.id(),control.version()));
        }
        return current;
    }

    private Review review(Object resource,Dossier file,UUID document,long version) {
        var coverage=origin(resource,file.scope(),false);
        boolean control=file.controlDocument().id().equals(document);
        var reference=control ? file.controlDocument() : file.balanceDocument();
        if (reference==null || !reference.id().equals(document) || reference.version()!=version || coverage.id().equals(document))
            throw new Unavailable();
        var sealed=new Document(document,version,digest(List.of("DEC-19",coverage,file,reference)));
        return new Review(file.scope(),coverage,sealed,file.day(),file.roles().controlReviewer(),
                control ? file.coveragePrior() : Math.addExact(file.coveragePrior(),1),file.controlPrior(),
                control?Kind.CONTROL:Kind.BALANCE,file.until(),control?file.controls():null,
                control?null:file.balance(),file.roster());
    }

    JdbcControlRevisions.Decision control(Object resource,Command command) {
        var file=find(resource,command.binding());
        var document=file.beneficiaryDocument();
        if (!command.evidence().equals(document.id())) return store.lock(resource,command);
        if (command.evidenceVersion()!=document.version()) throw new Unavailable();
        var original=store.lock(resource,new Command(command.binding(),file.controlDocument().id(),file.controlDocument().version()));
        var c=file.beneficiaryControls();
        return new JdbcControlRevisions.Decision(original.organization(),original.caseId(),original.caseRevision(),
                original.reviewer(),document.id(),document.version(),Optional.empty(),file.beneficiaryPrior(),
                original.validUntil(),c.disputed(),c.held(),c.restricted(),original.participants());
    }

    JdbcFreightDeductionApproval.Balance balance(Object resource,
            com.elogistic.backend.finance.api.FreightAdjustmentAccess.Binding binding,JdbcFreightDeductionApproval.Review review) {
        var file=original(resource,d->d.scope().organization().equals(binding.organization())
                && d.scope().shipment().equals(binding.shipment()));
        if (file.balanceDocument()==null) throw new Unavailable();
        var current=review(resource,file,file.balanceDocument().id(),file.balanceDocument().version());
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT FROM finance.cod_review_evidence WHERE id=? AND source_id=? AND source_version=?
                      AND source_digest=decode(?,'hex') AND kind='BALANCE')
                """,Boolean.class,review.sourceReceipt(),current.document().id(),current.document().version(),current.document().digest())))
            throw new Unavailable();
        return JdbcReviewedFreightCharges.committedBalance(jdbc,binding,review,file.roles());
    }
}
