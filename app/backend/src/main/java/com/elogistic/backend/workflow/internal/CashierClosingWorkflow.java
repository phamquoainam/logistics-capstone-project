package com.elogistic.backend.workflow.internal;

import java.util.UUID;

/** Finance owns the locked shift and proof of custody for all outstanding amounts. */
public interface CashierClosingWorkflow {
    <T> T review(String encoded, UUID request, UUID station, RemittanceWorkflow.Work<T> work);
    <T> T confirm(String encoded, UUID request, UUID station, UUID key, RemittanceWorkflow.Work<T> work);
    <T> T receipt(String encoded, UUID request, UUID station, UUID key, RemittanceWorkflow.Work<T> work);
}
