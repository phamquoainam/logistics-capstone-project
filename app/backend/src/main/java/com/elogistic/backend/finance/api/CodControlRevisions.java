package com.elogistic.backend.finance.api;

import com.elogistic.backend.finance.api.CodCaseAccess.Action;
import com.elogistic.backend.finance.api.CodCaseAccess.Binding;
import java.time.Instant;
import java.util.UUID;

/** Original-case confirmation and recovery. Decisions come only from the Finance evidence source. */
public interface CodControlRevisions {
    record Command(Binding binding, UUID evidence, long evidenceVersion) {
        public Command {
            if (binding == null || binding.action() != Action.COD_CONTROL_RECORD
                    || evidence == null || evidence.equals(new UUID(0,0)) || evidenceVersion < 1)
                throw new IllegalArgumentException();
        }
        @Override public String toString() { return "ControlCommand[redacted]"; }
    }

    record Receipt(UUID id, long revision, Instant recordedAt, boolean blocked) {
        public Receipt {
            if (id == null || id.equals(new UUID(0,0)) || revision < 1 || recordedAt == null)
                throw new CodReconciliationReceipts.Unavailable();
        }
        @Override public String toString() { return "ControlReceipt[redacted]"; }
    }

    Receipt record(CodCaseAccess access, Command command);
    Receipt receipt(CodCaseAccess access, Command command);
}
