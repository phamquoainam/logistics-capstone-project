package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.finance.api.RemittanceAccess;
import java.util.UUID;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Fixture-only Finance coordination; shared Identity guards stay in the owning module. */
public final class IsolatedCashierShiftPeople extends LocalTestCashierShiftPeople {
    public IsolatedCashierShiftPeople(DataSource source) { super(source); }

    /** For the owner of the locked Finance row only. Never take either account from the request. */
    @FunctionalInterface
    public interface HolderPair {
        void requireDistinct(Object resource, UUID station, UUID courier, UUID cashier);
    }

    /**
     * Inside RemittanceWorkflow.courier(SUBMIT) or cashier(CLOSE), including original receipt lookup.
     * Finance owns original-key, row, shift and receipt checks. No COUNT or history fallback.
     */
    public <T> T withHolder(RemittanceAccess.Action action, UUID actor, UUID station, RemittanceAccess access,
                            Function<HolderPair,T> work) {
        boolean nativeSide = action == RemittanceAccess.Action.SUBMIT;
        if ((!nativeSide && action != RemittanceAccess.Action.CLOSE) || !valid(actor) || !valid(station)
                || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)
                || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly() || !lock.tryLock()) throw denied();
        boolean registered = false;
        try {
            final class Pair implements HolderPair, TransactionSynchronization {
                boolean live = true;
                UUID submitter;
                Binding cashier;
                private void verify() {
                    if (!lock.isHeldByCurrentThread() || holder.isRollbackOnly()
                            || TransactionSynchronizationManager.getResource(source) != holder
                            || submitter == null || cashier == null || !submitters.contains(submitter)
                            || !valid(people.get(submitter)) || cashier.person().equals(people.get(submitter))
                            || !cashier.equals(current(cashier.member().account(), station, Role.R23))) throw denied();
                }
                @Override public void requireDistinct(Object resource, UUID site, UUID courier, UUID clerk) {
                    if (!live || !lock.isHeldByCurrentThread()
                            || TransactionSynchronizationManager.getResource(source) != holder) throw denied();
                    try {
                        if (resource != holder || !station.equals(site) || !valid(courier) || !valid(clerk)
                                || !actor.equals(nativeSide ? courier : clerk)) throw denied();
                        action.requireScope(holder, access, actor, station);
                        if (submitter == null) {
                            submitter = courier;
                            cashier = current(clerk, station, Role.R23);
                        }
                        if (!submitter.equals(courier) || !cashier.member().account().equals(clerk)) throw denied();
                        verify();
                    } catch (RuntimeException | Error failure) {
                        holder.setRollbackOnly();
                        throw failure;
                    }
                }
                @Override public void beforeCommit(boolean readOnly) {
                    if (readOnly) throw denied();
                    verify(); // Session and Station have their own guards. The callback is already closed.
                }
                @Override public void afterCompletion(int status) { lock.unlock(); }
            }
            action.requireScope(holder, access, actor, station);
            var pair = new Pair();
            TransactionSynchronizationManager.registerSynchronization(pair);
            registered = true;
            try {
                var result = work.apply(pair);
                pair.verify();
                action.requireScope(holder, access, actor, station);
                return result;
            } finally { pair.live = false; }
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        } finally { if (!registered) lock.unlock(); }
    }

}
