package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.orders.api.CompletedDeliveryOccurrences;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Synchronous TEST runner only. Observe the original worker calls, including a
 * rolled back event followed by a skipped poll. Never retry or print source data. */
final class DeliveryNoticePublicationProbe implements CompletedDeliveryOccurrences {
    private final CompletedDeliveryOccurrences source;
    private int polls, events, lookups, summaries, committed, rolledBack, unknown, unavailable;
    private int beforeCommit;
    private boolean observing;
    private long longestMillis;

    DeliveryNoticePublicationProbe(CompletedDeliveryOccurrences source) {
        this.source = source;
    }

    @Override public Page read(long after, int limit) {
        polls++;
        try {
            Page page = source.read(after, limit);
            events += page.items().size();
            return page;
        } catch (RuntimeException failure) {
            unavailable++;
            throw failure;
        }
    }

    @Override public Optional<Event> find(UUID event) {
        // The worker owns one transaction per event. Repeated currentness
        // checks for that event must not be counted as new transactions.
        if (!observing) {
            long start = System.nanoTime();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                // Registered at first source lookup, before the recipient's
                // commit checks. A rollback after this point is not a feed error.
                @Override public void beforeCommit(boolean readOnly) { beforeCommit++; }
                @Override public void afterCompletion(int status) {
                    observing = false;
                    if (status == STATUS_COMMITTED) committed++;
                    else if (status == STATUS_ROLLED_BACK) rolledBack++;
                    else unknown++;
                    longestMillis = Math.max(longestMillis, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
                }
            });
            observing = true;
        }
        lookups++;
        try {
            return source.find(event);
        } catch (RuntimeException failure) {
            unavailable++;
            throw failure;
        }
    }

    @Override public Page forShipment(UUID shipment, long after, int limit) {
        summaries++;
        try {
            return source.forShipment(shipment, after, limit);
        } catch (RuntimeException failure) {
            unavailable++;
            throw failure;
        }
    }

    void verifyBeforeCustomer(JdbcTemplate jdbc, UUID shipment) {
        // One consistent snapshot. Do not hide additional rows with a state
        // filter. Only counts and elapsed time can reach the test report.
        jdbc.query("""
            SELECT count(*) AS total,
              count(CASE WHEN state='QUEUED' THEN 1 END) AS queued,
              count(CASE WHEN state='BLOCKED' THEN 1 END) AS blocked,
              count(CASE WHEN state='FAILED' THEN 1 END) AS failed,
              count(CASE WHEN state='PUBLISHED' THEN 1 END) AS published,
              count(CASE WHEN attempts=1 THEN 1 END) AS first_attempt,
              count(read_at) AS already_read,
              count(CASE WHEN notice_type='DELIVERY_COMPLETED' AND state='PUBLISHED'
                AND attempts=1 AND read_at IS NULL AND published_at IS NOT NULL
                AND channel='IN_APP' AND source_event_id=(
                    SELECT event_id FROM orders.delivery_attempt WHERE shipment_id=?
                    AND outcome='DELIVERED' ORDER BY source_position DESC LIMIT 1)
                THEN 1 END) AS matched
            FROM notification.shipment_notice WHERE source_kind='DELIVERY' AND shipment_id=?
            """, rows -> {
            rows.next();
            String report = "DELIVERY_NOTICE_BEFORE_CUSTOMER polls=" + polls + " events=" + events
                + " lookups=" + lookups + " summaries=" + summaries + " unavailable=" + unavailable
                + " committed=" + committed + " rolledBack=" + rolledBack + " unknown=" + unknown
                + " beforeCommit=" + beforeCommit + " longestMillis=" + longestMillis + " total=" + rows.getInt("total")
                + " queued=" + rows.getInt("queued") + " blocked=" + rows.getInt("blocked")
                + " failed=" + rows.getInt("failed") + " published=" + rows.getInt("published")
                + " firstAttempt=" + rows.getInt("first_attempt") + " alreadyRead=" + rows.getInt("already_read")
                + " matched=" + rows.getInt("matched");
            System.out.println(report);
            assertEquals(1, rows.getInt("total"), report);
            assertEquals(1, rows.getInt("matched"), report);
            return null;
        }, shipment, shipment);
    }
}
