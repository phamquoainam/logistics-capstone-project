package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.api.MerchantCodStatement;
import com.elogistic.backend.finance.api.MerchantCodStatement.Payment;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Project only from the owner's closed period and finalized allocations, never from a live preview. */
public final class SettlementStatement {
    record Finalized(UUID organization, UUID period, LocalDate businessDate, UUID settlement, long revision,
                     SettlementCalculation.Preview allocations) {
        Finalized {
            if (allocations == null || !allocations.period().organization().equals(organization)
                    || !allocations.period().id().equals(period) || !allocations.period().businessDate().equals(businessDate)
                    || settlement == null
                    || settlement.equals(new UUID(0, 0)) || revision < 1 || allocations.netVnd() < 0)
                throw invalid();
        }
        @Override public String toString() { return "FinalizedSettlement[redacted]"; }
    }

    private SettlementStatement() {}

    /** Original immutable Finance journal, never a client or Merchant request. */
    public record Entry(UUID id, long revision, String kind, UUID previous, UUID actor, UUID key,
                        byte[] digest, UUID resultReceipt) {
        public Entry {
            if (!valid(id) || !valid(actor) || !valid(key) || digest==null || digest.length!=32
                    || (revision==4 ? !valid(resultReceipt) : resultReceipt!=null)) throw invalid();
            digest=digest.clone();
        }
        @Override public byte[] digest() { return digest.clone(); }
        @Override public String toString() { return "SettlementEntry[redacted]"; }
    }

    /** A definitive receipt supplied independently of the journal. Unknown outcomes cannot produce one. */
    public record Result(UUID organization, UUID settlement, UUID attempt, UUID originalKey,
                         UUID receipt, long amountVnd, boolean succeeded) {
        @Override public String toString() { return "SettlementResult[redacted]"; }
    }

    public interface Results {
        Result lookup(UUID organization, UUID attempt, UUID receipt);
    }

    public static Optional<MerchantCodStatement> fromJournal(UUID id, SettlementCalculation.Preview value,
                                                             List<Entry> journal, Results results) {
        var rows=List.copyOf(journal);
        validate(id,value,rows);
        if (rows.size()==1) return Optional.empty();
        var period=value.period();
        var snapshot=new Finalized(period.organization(),period.id(),period.businessDate(),id,rows.get(1).revision(),value);
        if (value.netVnd()==0) {
            if (rows.size()!=2) throw invalid();
            return Optional.of(zeroNet(snapshot));
        }
        return Optional.of(approved(snapshot,history(id,value,rows,results)));
    }

    static void validate(UUID id, SettlementCalculation.Preview value, List<Entry> rows) {
        if (!valid(id) || rows.isEmpty() || rows.size()>4 || value.netVnd()<0
                || rows.stream().map(Entry::id).distinct().count()!=rows.size()) throw invalid();
        var expected=List.of("PREPARED","APPROVED","PAYOUT_REQUESTED");
        var source=HexFormat.of().parseHex(value.sourceDigest());
        for (int i=0;i<rows.size();i++) {
            var entry=rows.get(i);
            if (entry.revision()!=i+1 || !Objects.equals(entry.previous(),i==0 ? null : rows.get(i-1).id())
                    || (i<3 && !expected.get(i).equals(entry.kind()))
                    || !Arrays.equals(source,entry.digest())) throw invalid();
        }
    }

    /** Only after validating the complete event chain and positive approved allocation. */
    static SettlementPayout.History history(UUID id, SettlementCalculation.Preview value, List<Entry> rows, Results results) {
        if (rows.size()<2 || value.netVnd()<=0) throw invalid();
        var approval=rows.get(1);
        var period=value.period();
        var approved=new SettlementPayout.Approval(period.organization(),id,approval.revision(),approval.actor(),
                value.netVnd(),value.sourceDigest());
        if (rows.size()==2) return new SettlementPayout.Unattempted(approved);
        var payment=rows.get(2);
        if (payment.actor().equals(approval.actor())) throw invalid();
        var command=new SettlementPayout.Command(period.organization(),id,approval.revision(),payment.actor(),payment.key());
        var pending=new SettlementPayout.Pending(approved,new SettlementPayout.Attempt(payment.id(),command,value.netVnd()));
        if (rows.size()==3) return pending;
        var result=rows.get(3);
        if (results==null || !payment.actor().equals(result.actor()) || !payment.key().equals(result.key())
                || !Arrays.equals(payment.digest(),result.digest())) throw invalid();
        var proof=results.lookup(period.organization(),payment.id(),result.resultReceipt());
        if (proof==null || !payment.key().equals(proof.originalKey()) || !result.resultReceipt().equals(proof.receipt()))
            throw invalid();
        var outcome=proof.succeeded() ? SettlementPayout.Outcome.SUCCEEDED : SettlementPayout.Outcome.FAILED;
        if (!outcome.name().equals(result.kind())) throw invalid();
        var receipt=new SettlementPayout.Receipt(proof.receipt(),proof.attempt(),proof.organization(),
                proof.settlement(),proof.amountVnd(),outcome);
        return new SettlementPayout.Resolved(pending,receipt);
    }

    private static boolean valid(UUID id) { return id!=null && !id.equals(new UUID(0,0)); }

    static MerchantCodStatement approved(Finalized snapshot, SettlementPayout.History history) {
        if (snapshot == null || history == null) throw invalid();
        var approval = history.approval();
        if (!snapshot.organization().equals(approval.organization())
                || !snapshot.settlement().equals(approval.settlement()) || snapshot.revision() != approval.revision()
                || !snapshot.allocations().sourceDigest().equals(approval.sourceDigest())
                || snapshot.allocations().netVnd() != approval.netVnd()) throw invalid();
        return project(snapshot, switch (history) {
            case SettlementPayout.Unattempted initial -> Payment.APPROVED;
            case SettlementPayout.Pending request -> Payment.AWAITING_RESULT;
            case SettlementPayout.Resolved result -> switch (result.receipt().outcome()) {
                case SUCCEEDED -> Payment.PAID;
                case FAILED -> Payment.FAILED;
            };
        });
    }

    /** A zero balance requires completed allocation and must not synthesize a payout request or result. */
    static MerchantCodStatement zeroNet(Finalized snapshot) {
        if (snapshot == null || snapshot.allocations().netVnd() != 0) throw invalid();
        return project(snapshot, Payment.NOT_REQUIRED);
    }

    private static MerchantCodStatement project(Finalized snapshot, Payment payment) {
        var allocation = snapshot.allocations();
        return new MerchantCodStatement(snapshot.organization(), snapshot.settlement(), snapshot.businessDate(),
                allocation.items().stream().map(row ->
                        new MerchantCodStatement.Shipment(row.shipment(), row.vnd())).toList(),
                allocation.deductions().stream().map(row ->
                        new MerchantCodStatement.Deduction(row.charge(), row.approvedVnd())).toList(),
                allocation.grossVnd(), allocation.deductionsVnd(), allocation.netVnd(), payment);
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("STATEMENT_UNAVAILABLE");
    }
}
