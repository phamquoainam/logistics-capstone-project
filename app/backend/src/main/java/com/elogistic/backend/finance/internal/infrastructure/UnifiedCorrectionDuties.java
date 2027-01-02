package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodCaseAccess.*;
import com.elogistic.backend.finance.api.CodCorrections;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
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

/** Operator-attested TEST assignments. The immutable count and locked shift remain authoritative. */
final class UnifiedCorrectionDuties implements CodCorrections.Duties, JdbcCodCorrections.Evidence {
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS,DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                    DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .build();
    private final Environment environment;
    private final ReconciliationReadTransaction transactions;
    private final JdbcTemplate jdbc;

    UnifiedCorrectionDuties(DataSource db, Environment environment) {
        this.environment=environment;
        transactions=new ReconciliationReadTransaction(db,"TEST");
        jdbc=new JdbcTemplate(db);
        jdbc.setQueryTimeout(5);
    }

    record Duty(UUID assignment, long version, UUID actor, Action permission, Instant from, Instant until, boolean revoked) {
        Duty {
            if (invalid(assignment) || version<1 || invalid(actor) || permission==null || from==null || until==null
                    || !from.isBefore(until)) throw new SecurityException();
        }
        void check(Instant now) {
            if (revoked || now.isBefore(from) || !now.isBefore(until)) throw new SecurityException();
        }
        @Override public String toString() { return "CorrectionDuty[redacted]"; }
    }

    record Case(UUID caseId, UUID collection, UUID beneficiary, UUID obligation, UUID station, UUID shift,
                long shiftVersion, long differenceVnd, UUID verifiedExcessOwner, Duty courier, Duty cashier, UUID cashierKey) {
        Case {
            if (invalid(caseId) || invalid(collection) || invalid(beneficiary) || invalid(obligation) || invalid(station)
                    || invalid(shift) || shiftVersion<1 || differenceVnd<1 || invalid(cashierKey)
                    || courier.permission()!=Action.COD_CORRECTION_COURIER || cashier.permission()!=Action.COD_CORRECTION_CASHIER
                    || courier.actor().equals(cashier.actor()) || courier.assignment().equals(cashier.assignment())
                    || verifiedExcessOwner!=null && !verifiedExcessOwner.equals(courier.actor())) throw new SecurityException();
        }
        Duty assigned(Binding binding) {
            if (binding.revision()!=1 || !caseId.equals(binding.caseId()) || !station.equals(binding.scopeId()))
                throw new SecurityException();
            if (binding.action()==courier.permission()) return courier;
            if (binding.action()!=cashier.permission() || binding.operation()!=Operation.PREVIEW
                    && !cashierKey.equals(binding.originalKey())) throw new SecurityException();
            return cashier;
        }
        JdbcCodCorrections.Scope scope() {
            return new JdbcCodCorrections.Scope(beneficiary,obligation,shift,shiftVersion,Optional.ofNullable(verifiedExcessOwner));
        }
        @Override public String toString() { return "CorrectionCase[redacted]"; }
    }

    private static boolean invalid(UUID id) { return id==null || id.equals(new UUID(0,0)); }

    private Case read(java.util.function.Predicate<Case> predicate) {
        try {
            var file=Path.of(environment.getRequiredProperty("finance.unified.correction-file"));
            if (!"true".equals(environment.getProperty("finance.reconciliation.corrections.enabled"))
                    || !file.isAbsolute() || Files.size(file)>1_048_576) throw new Unavailable();
            var cases=List.of(JSON.readValue(Files.readAllBytes(file),Case[].class));
            var selected=cases.stream().filter(predicate).toList();
            if (selected.size()!=1) throw new Unavailable();
            return selected.getFirst();
        } catch (RuntimeException | java.io.IOException invalid) { throw new Unavailable(); }
    }

    @Override public UUID candidate(UUID station,UUID collection) {
        return read(c->c.station().equals(station) && c.collection().equals(collection)).caseId();
    }

    private Case current(Object resource,Binding binding) {
        if (resource!=transactions.current() || TransactionSynchronizationManager.isCurrentTransactionReadOnly())
            throw new SecurityException();
        var item=read(c->c.caseId().equals(binding.caseId()));
        item.assigned(binding).check(jdbc.queryForObject("SELECT clock_timestamp()",java.sql.Timestamp.class).toInstant());
        return item;
    }

    @Override public Assignment requireCurrent(Object resource,UUID actor,Binding binding) {
        var duty=current(resource,binding).assigned(binding);
        if (!duty.actor().equals(actor)) throw new SecurityException();
        return new Assignment(actor,duty.assignment(),duty.version(),binding);
    }

    @Override public JdbcCodCorrections.Scope locate(Object resource,Binding binding) {
        var item=current(resource,binding);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (readOnly || !item.equals(current(resource,binding))) throw new SecurityException();
            }
        });
        return item.scope();
    }

    @Override public JdbcCodCorrections.Scope verify(Object resource,Binding binding,CodCorrections.Offer offer,boolean recovery) {
        var item=current(resource,binding);
        if (!offer.caseId().equals(item.caseId()) || !item.collection().equals(offer.collectionId())
                || offer.step().permission!=binding.action() || offer.differenceVnd()!=item.differenceVnd()
                || !Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (
                      SELECT 1 FROM finance.cod_discrepancy_revision d
                      JOIN finance.cod_reconciliation_line l ON l.discrepancy_id=d.id AND l.obligation_id=d.obligation_id
                      JOIN finance.cod_collection c ON c.id=l.collection_id AND c.obligation_id=l.obligation_id
                      JOIN finance.cod_cashier_shift_revision s ON s.shift_id=? AND s.revision=?
                      WHERE d.case_id=? AND d.revision=1 AND d.decision='OPEN' AND l.collection_id=?
                        AND l.outcome='EXCLUDED' AND l.exclusion_reason IN ('DISCREPANCY','FINANCIAL_HOLD')
                        AND c.courier_id=? AND s.cashier_id=? AND s.station_id=?)
                    """,Boolean.class,item.shift(),item.shiftVersion(),item.caseId(),item.collection(),
                        item.courier().actor(),item.cashier().actor(),item.station()))) throw new Unavailable();
        if (!recovery) JdbcReconciliationSources.requireCorrectionHold(jdbc,item.beneficiary(),item.obligation());
        return item.scope();
    }
}
