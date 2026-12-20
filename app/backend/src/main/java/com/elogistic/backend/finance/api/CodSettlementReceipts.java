package com.elogistic.backend.finance.api;

import com.elogistic.backend.finance.api.CodSettlementAccess.Action;
import com.elogistic.backend.finance.api.CodSettlementAccess.Operation;
import com.elogistic.backend.finance.api.CodSettlementHistory.Stage;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

/** Read admission only. An absent receipt leaves the command outcome unknown. */
public interface CodSettlementReceipts {
    Optional<Receipt> lookup(CodSettlementAccess access, Original original);

    /** PREPARE binds period and day. APPROVE and PAYOUT bind the exact predecessor of revision 1 or 2. */
    record Original(Operation command, UUID reference, LocalDate businessDate, UUID settlement,
                    long revision, String digest) {
        public Original {
            if (command==null || !valid(reference) || digest==null || !digest.matches("[0-9a-f]{64}"))
                throw invalid();
            if (command.action()==Action.PREPARE) {
                if (businessDate==null || businessDate.getYear()<1 || businessDate.getYear()>9999
                        || settlement!=null || revision!=0) throw invalid();
            } else if (command.action()==Action.READ || businessDate!=null || !valid(settlement)
                    || revision!=(command.action()==Action.APPROVE ? 1 : 2)) throw invalid();
        }
        @Override public String toString() { return "OriginalSettlement[redacted]"; }
    }

    /** The command receipt stays stable when a later payout result becomes available. */
    record Receipt(Original original, UUID settlement, UUID reference, long netVnd, Stage stage, UUID resultReceipt) {
        public Receipt {
            if (original==null || !valid(settlement) || !valid(reference) || stage==null || netVnd<0
                    || (original.settlement()!=null && !settlement.equals(original.settlement()))) throw invalid();
            boolean terminal=stage==Stage.SUCCEEDED || stage==Stage.FAILED;
            if (terminal ? !valid(resultReceipt) : resultReceipt!=null) throw invalid();
            switch (original.command().action()) {
                case PREPARE -> { if (stage!=Stage.PREPARED) throw invalid(); }
                case APPROVE -> { if (stage!=Stage.APPROVED) throw invalid(); }
                case PAYOUT -> { if (netVnd==0 || (!terminal && stage!=Stage.PAYOUT_REQUESTED)) throw invalid(); }
                default -> throw invalid();
            }
        }
        @Override public String toString() { return "SettlementReceipt[redacted]"; }
    }

    final class Conflict extends IllegalStateException {
        public Conflict() { super("SETTLEMENT_KEY_CONFLICT"); }
    }
    private static boolean valid(UUID value) { return value!=null && !value.equals(new UUID(0,0)); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("INVALID_SETTLEMENT_COMMAND"); }
}
