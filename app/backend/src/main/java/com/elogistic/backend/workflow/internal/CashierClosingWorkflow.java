package com.elogistic.backend.workflow.internal;

import java.util.UUID;

/** Identity binds the actual FINANCE route, Station and original key to one operation.
 * Proofs and the physical transaction remain owned by the issuer through commit. */
public interface CashierClosingWorkflow {
    <T> T review(String encoded, UUID request, UUID station, RemittanceWorkflow.Work<T> work);
    <T> T confirm(String encoded, UUID request, UUID station, UUID key, RemittanceWorkflow.Work<T> work);
    <T> T receipt(String encoded, UUID request, UUID station, UUID key, RemittanceWorkflow.Work<T> work);
}
