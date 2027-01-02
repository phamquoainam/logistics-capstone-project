package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.*;
import com.elogistic.backend.orders.api.FailedDeliveryCommands.*;
import com.elogistic.backend.orders.api.FailedDeliveryReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;

/** Only accessed inside the owning transaction. Commands lock in V74 order. */
final class FailedDeliveryLedger {
    private final JdbcTemplate jdbc;
    private final String environment;
    static final DeliveryRestrictionReads.Policy POLICY = new DeliveryRestrictionReads.Policy("CUR-07","2026-12-15");
    FailedDeliveryLedger(JdbcTemplate jdbc,String environment) {
        this.jdbc=jdbc;
        this.environment=environment;
    }

    void lock(List<Binding> bindings) {
        var ordered = bindings.stream().map(Binding::parcelId).distinct().sorted().toList();
        if (ordered.isEmpty() || ordered.size()!=bindings.size()) throw invalid();
        jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock(5279420865908921433)",(r,n)->0);
        jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock_shared(730021,1)",(r,n)->0);
        for(var id:ordered) jdbc.query("""
                SELECT pg_catalog.pg_advisory_xact_lock_shared(pg_catalog.hashtextextended(
                  'orders.delivery_restriction_revision/v1:'||?::text,0))
                """,(r,n)->0,id);
        for(var id:ordered) jdbc.query("""
                SELECT pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(
                  'orders.terminal_delivery_revision/v1:'||?::text,0))
                """,(r,n)->0,id);
    }

    static IllegalStateException invalid() { return new IllegalStateException("FAILED_DELIVERY_NOT_CURRENT"); }

    /** The unique immutable V93 root survives later attempts and dispositions. */
    Revision initial(Release original) {
        var roots=jdbc.query("""
                SELECT id FROM orders.failed_delivery_source
                 WHERE environment=? AND policy_reference=? AND policy_version=?
                   AND shipment_id=? AND parcel_id=? AND assignment_id=? AND assignment_version=?
                   AND courier_id=? AND movement_id=? AND custody_version=?
                """,(r,n)->new Revision(id(r,"id"),1),environment,POLICY.reference(),POLICY.version(),
                original.binding().shipmentId(),original.binding().parcelId(),original.assignment().id(),
                original.assignment().version(),original.courierId(),original.movementId(),original.custodyVersion());
        if (roots.size()!=1) throw invalid();
        return roots.getFirst();
    }

    void initialize(UUID operation, Release item) {
        jdbc.update("""
                INSERT INTO orders.failed_delivery_source(shipment_id,parcel_id,environment,assignment_id,
                  assignment_version,courier_id,release_operation_id,movement_id,custody_version,policy_reference,policy_version)
                VALUES(?,?,?,?,?,?,?,?,?,?,?)
                """,item.binding().shipmentId(),item.binding().parcelId(),environment,item.assignment().id(),
                item.assignment().version(),item.courierId(),operation,item.movementId(),item.custodyVersion(),
                POLICY.reference(),POLICY.version());
    }

    record State(Release original, Release effective, Source source, AttemptEvidence evidence,
                 UUID handback, DeliveryRestrictionReads.Available restrictions) {
        Result result() { return evidence==null ? new NoFailure(original,source,0) : evidence.failure(); }
        void require(Expected expected) {
            if (!effective.equals(expected.release()) || evidence==null
                    || !source.history().equals(expected.history()) || !evidence.failure().attempt().equals(expected.attempt()))
                throw invalid();
        }
        Revision predecessor(Release proposed) {
            if (evidence==null) {
                if (!original.equals(proposed)) throw invalid();
                return null;
            }
            if (!(evidence.failure().disposition() instanceof Decision d) || d.kind()!=Kind.REATTEMPT_APPROVED
                    || !effective.binding().equals(proposed.binding()) || !effective.courierId().equals(proposed.courierId())
                    || !effective.movementId().equals(proposed.movementId()) || effective.custodyVersion()!=proposed.custodyVersion()
                    || effective.assignment().id().equals(proposed.assignment().id())) throw invalid();
            return d.reference();
        }
    }

    private static UUID id(ResultSet r,String key) throws SQLException { return r.getObject(key,UUID.class); }

    /** Scope the bounded page first. An incomplete or foreign source must fail, never disappear as empty. */
    List<Revision> candidateRefs(UUID station, UUID courier, UUID start, int size) {
        return jdbc.query("""
                SELECT r.id,r.revision,r.item_count,(
                    SELECT count(*) FROM orders.handback_request_item i
                      JOIN orders.failed_delivery_source s ON s.id=i.source_id
                      JOIN orders.failed_delivery_disposition d ON d.source_id=s.id AND d.attempt_id=i.attempt_id
                           AND ((d.request_id=i.request_id AND d.kind='HANDBACK')
                             OR (s.environment='TEST' AND d.id=(to_jsonb(i)->>'expired_approval_id')::uuid
                                 AND d.kind='REATTEMPT_APPROVED' AND d.revision=3
                                 AND to_jsonb(i)->>'successor_assignment_id' IS NOT NULL))
                     WHERE i.request_id=r.id AND s.environment=? AND s.policy_reference=? AND s.policy_version=?
                ) AS verified
                FROM (SELECT id,revision,item_count FROM orders.handback_request
                       WHERE courier_id=? AND station_id=? AND id>=? ORDER BY id LIMIT ?) r
                ORDER BY r.id
                """,(r,n)->{
            if (r.getLong("verified")!=r.getInt("item_count")) throw invalid();
            return new Revision(id(r,"id"),r.getLong("revision"));
        },environment,POLICY.reference(),POLICY.version(),courier,station,start,size);
    }

    /** Immutable request as designated, even if restrictions or possession have since changed. */
    HandbackRequestReads.Designation originalDesignation(Revision request) {
        record Row(Revision station, UUID courier, UUID shipment, int count, HandbackRequestReads.Item item) {}
        var rows=jdbc.query("""
                SELECT r.station_id,r.station_version,r.shipment_id,r.courier_id,r.item_count,
                       i.parcel_id,i.source_id,i.attempt_id,
                       CASE WHEN d.kind='HANDBACK' THEN a.assignment_id
                         ELSE (to_jsonb(i)->>'successor_assignment_id')::uuid END assignment_id,
                       CASE WHEN d.kind='HANDBACK' THEN a.assignment_version ELSE 1 END assignment_version,
                       s.movement_id,s.custody_version,d.revision
                  FROM orders.handback_request r
                  JOIN orders.handback_request_item i ON i.request_id=r.id
                  JOIN orders.failed_delivery_source s ON s.id=i.source_id
                  JOIN orders.failed_delivery_attempt a ON a.id=i.attempt_id AND a.source_id=s.id
                  JOIN orders.failed_delivery_disposition d ON d.source_id=s.id
                       AND d.attempt_id=a.id AND d.attempt_history=a.history_version
                       AND ((d.kind='HANDBACK' AND d.request_id=r.id) OR
                            (s.environment='TEST' AND d.kind='REATTEMPT_APPROVED' AND d.revision=3
                             AND d.id=(to_jsonb(i)->>'expired_approval_id')::uuid AND a.attempt_number=1
                             AND r.created_at>=a.failed_at+interval '24 hours'
                             AND (to_jsonb(i)->>'successor_assignment_id')::uuid<>a.assignment_id))
                 WHERE r.id=? AND r.revision=? AND s.environment=?
                   AND s.policy_reference=? AND s.policy_version=?
                 ORDER BY i.parcel_id
                """,(r,n)->{
            var shipment=id(r,"shipment_id");
            var courier=id(r,"courier_id");
            var release=new Release(new Binding(id(r,"parcel_id"),shipment),
                    new Revision(id(r,"assignment_id"),r.getLong("assignment_version")),
                    courier,id(r,"movement_id"),r.getLong("custody_version"));
            var item=new HandbackRequestReads.Item(release,new Revision(id(r,"attempt_id"),1),
                    new Revision(id(r,"source_id"),r.getLong("revision")));
            return new Row(new Revision(id(r,"station_id"),r.getLong("station_version")),
                    courier,shipment,r.getInt("item_count"),item);
        },request.id(),request.version(),environment,POLICY.reference(),POLICY.version());
        if (rows.isEmpty() || rows.size()!=rows.getFirst().count()) throw invalid();
        var head=rows.getFirst();
        return new HandbackRequestReads.Designation(request,head.station(),head.shipment(),head.courier(),
                rows.stream().map(Row::item).toList());
    }

    // Never infer expiration from the absence of a second attempt. Check the locked approval,
    // the original PG clock and the absence of conflicting writes independently.
    HandbackRequestReads.Item expiredFirst(State state,Revision approval) {
        var evidence=state.evidence();
        if(!"TEST".equals(environment) || evidence==null || !state.original().equals(state.effective())
                || state.handback()!=null || evidence.failure().confirmedAttempts()!=1
                || state.source().history().version()!=3
                || !(evidence.failure().disposition() instanceof Decision d)
                || !d.reference().equals(approval) || d.kind()!=Kind.REATTEMPT_APPROVED
                || !Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS(SELECT FROM orders.failed_delivery_attempt a
                      JOIN orders.failed_delivery_disposition d ON d.attempt_id=a.id AND d.source_id=a.source_id
                     WHERE a.id=? AND a.source_id=? AND a.attempt_number=1 AND a.history_version=2
                       AND d.id=? AND d.attempt_history=2 AND d.revision=3 AND d.kind='REATTEMPT_APPROVED'
                       AND d.decided_at>=a.failed_at AND d.decided_at<a.failed_at+interval '24 hours'
                       AND clock_timestamp()>=a.failed_at+interval '24 hours'
                       AND NOT EXISTS(SELECT FROM orders.failed_delivery_attempt b
                                      WHERE b.source_id=a.source_id AND b.attempt_number=2)
                       AND NOT EXISTS(SELECT FROM orders.delivery_pod_reservation p
                                      WHERE p.parcel_id=a.parcel_id AND p.expires_at>clock_timestamp()))
                    """,Boolean.class,evidence.failure().attempt().id(),state.source().history().id(),approval.id())))
            throw invalid();
        return new HandbackRequestReads.Item(state.original(),evidence.failure().attempt(),
                new Revision(state.source().history().id(),2));
    }

    // Resolve only immutable identifiers before Dispatch acquires its command lock.
    // The normal approval path independently locks and checks the current ledger.
    FirstFailureReads.Original first(Binding item, Revision assignment, UUID actor, UUID key, boolean recorded) {
        var rows=jdbc.query("""
                SELECT s.id,s.release_operation_id,s.courier_id,s.movement_id,s.custody_version,
                       a.id attempt,a.history_version
                  FROM orders.failed_delivery_source s
                  JOIN orders.failed_delivery_attempt a ON a.source_id=s.id
                   AND (a.assignment_id,a.assignment_version)=(s.assignment_id,s.assignment_version)
                   AND a.attempt_number=1 AND a.history_version=2
                  LEFT JOIN orders.failed_delivery_disposition d ON d.source_id=s.id AND d.attempt_id=a.id
                 WHERE s.environment=? AND s.shipment_id=? AND s.parcel_id=?
                   AND s.assignment_id=? AND s.assignment_version=?
                   AND s.policy_reference=? AND s.policy_version=?
                   AND CASE WHEN ? THEN d.kind='REATTEMPT_APPROVED' AND d.revision=3
                                AND d.actor_id=? AND d.original_key=? AND d.attempt_history=a.history_version
                            ELSE d.id IS NULL END
                """,(r,n)->{
            var release=new Release(item,assignment,id(r,"courier_id"),id(r,"movement_id"),r.getLong("custody_version"));
            var expected=new Expected(release,new Revision(id(r,"attempt"),1),
                    new Revision(id(r,"id"),r.getLong("history_version")));
            return new FirstFailureReads.Original(expected,id(r,"release_operation_id"));
        },environment,item.shipmentId(),item.parcelId(),assignment.id(),assignment.version(),
                POLICY.reference(),POLICY.version(),recorded,actor,key);
        if (rows.size()!=1) throw invalid();
        return rows.getFirst();
    }

    Optional<State> state(Binding item) {
        return state(item, false);
    }

    HandbackRequestReads.Undelivered undelivered(Revision request, HandbackRequestReads.Item item) {
        var binding = item.release().binding();
        var latest = state(binding).orElseThrow(FailedDeliveryLedger::invalid);
        if (!request.id().equals(latest.handback()) || !item.release().equals(latest.effective())
                || !item.history().equals(latest.source().history()) || latest.evidence() == null
                || !item.attempt().equals(latest.evidence().failure().attempt())) throw invalid();
        if (latest.evidence().failure().confirmedAttempts() == 1) {
            if (!latest.original().equals(latest.effective()) || item.history().version() != 3) throw invalid();
            return new HandbackRequestReads.Undelivered(latest.evidence(), Optional.empty());
        }
        var first = state(binding, true).orElseThrow(FailedDeliveryLedger::invalid);
        if (!first.original().equals(latest.original()) || !first.effective().equals(latest.original())
                || first.evidence() == null || first.handback() != null) throw invalid();
        first.predecessor(latest.effective());
        return new HandbackRequestReads.Undelivered(latest.evidence(), Optional.of(first.evidence()));
    }

    /** Reuse the terminal, POD, restriction and policy predicates for the immutable first decision. */
    private Optional<State> state(Binding item, boolean firstOnly) {
        return jdbc.query("""
                SELECT s.*,a.id attempt,a.assignment_id effective_id,a.assignment_version effective_version,
                       a.attempt_number,a.history_version,a.reason,a.contact_outcome,a.site_verification,
                       a.courier_confirmed,a.failed_at,d.id decision,d.kind,d.revision decision_version,d.request_id,
                       f.source_reference restriction_source,f.revision restriction_version,f.policy_reference restriction_policy
                  FROM orders.failed_delivery_source s
                  JOIN orders.terminal_delivery_revision t ON t.parcel_id=s.parcel_id AND t.shipment_id=s.shipment_id
                  JOIN orders.terminal_delivery_source catalog ON catalog.reference=t.source_reference
                  JOIN LATERAL (SELECT * FROM orders.delivery_restriction_revision fr
                    WHERE fr.parcel_id=s.parcel_id AND fr.shipment_id=s.shipment_id ORDER BY revision DESC LIMIT 1) f ON true
                  LEFT JOIN LATERAL (SELECT * FROM orders.failed_delivery_attempt ar
                    WHERE ar.source_id=s.id AND (NOT ? OR ar.attempt_number=1) ORDER BY attempt_number DESC LIMIT 1) a ON true
                  LEFT JOIN orders.failed_delivery_disposition d ON d.attempt_id=a.id
                 WHERE s.parcel_id=? AND s.shipment_id=? AND s.environment=?
                   AND s.policy_reference=? AND s.policy_version=?
                   AND catalog.environment=s.environment AND catalog.revision=1
                   AND catalog.policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206' AND catalog.policy_version='1'
                   AND catalog.schema_version='TERMINAL_DELIVERY_SOURCE_1' AND t.revision=1 AND t.observation='NONE'
                   AND (f.policy_reference='M3-OPS09A-LOCAL-20261204' OR (
                        s.environment='TEST' AND f.source_kind='BOOKING_BASELINE' AND f.revision=1
                        AND f.policy_reference IN ('BUSINESS_COD_CASH_V1','PERSONAL_COD_CASH_V1')
                        AND EXISTS (SELECT FROM orders.pilot_shipment b WHERE b.id=s.shipment_id
                          AND b.quote_snapshot#>>'{codSelection,policyVersion}'=f.policy_reference
                          AND b.quote_snapshot#>>'{codSelection,environment}'=s.environment)))
                   AND f.policy_version='1'
                   AND f.restriction_disposition='CLEAR' AND f.hold_disposition='CLEAR'
                   AND f.cancellation_disposition='CLEAR' AND f.return_disposition='CLEAR'
                   AND NOT EXISTS (SELECT FROM orders.terminal_delivery_revision WHERE parcel_id=s.parcel_id AND revision<>1)
                   AND NOT EXISTS (SELECT FROM orders.delivery_attempt WHERE parcel_id=s.parcel_id)
                   AND NOT EXISTS (SELECT FROM orders.delivery_pod_evidence WHERE parcel_id=s.parcel_id)
                """,(r,n)->decode(r,item),firstOnly,item.parcelId(),item.shipmentId(),environment,
                POLICY.reference(),POLICY.version()).stream().findFirst();
    }

    private State decode(ResultSet r,Binding item) throws SQLException {
        var original = new Release(item,new Revision(id(r,"assignment_id"),r.getLong("assignment_version")),
                id(r,"courier_id"),id(r,"movement_id"),r.getLong("custody_version"));
        var clear = new DeliveryRestrictionReads.Check(DeliveryRestrictionReads.Disposition.CLEAR,DeliveryRestrictionReads.Reason.NONE);
        var verified = new DeliveryRestrictionReads.Available(new DeliveryRestrictionReads.Snapshot(item,
                id(r,"restriction_source"),r.getLong("restriction_version"),
                new DeliveryRestrictionReads.Policy(r.getString("restriction_policy"),"1"),clear,clear,clear,clear));
        UUID attempt=id(r,"attempt"), request=id(r,"request_id");
        long version = attempt==null ? 1 : r.getLong("history_version");
        if (id(r,"decision")!=null) version=r.getLong("decision_version");
        var source = new Source(new Revision(id(r,"id"),version),POLICY,2);
        if (attempt==null) return new State(original,original,source,null,null,verified);
        var effective=new Release(item,new Revision(id(r,"effective_id"),r.getLong("effective_version")),
                original.courierId(),original.movementId(),original.custodyVersion());
        var ref=new Revision(attempt,1);
        Disposition decision = request!=null || id(r,"decision")==null ? new NoDecision()
                : new Decision(new Revision(id(r,"decision"),version),ref,Kind.valueOf(r.getString("kind")));
        var failed=new Failed(effective,source,r.getInt("attempt_number"),ref,decision);
        var contact=VerifiedContact.verify(ContactOutcome.valueOf(r.getString("contact_outcome")),
                SiteVerification.valueOf(r.getString("site_verification")));
        return new State(original,effective,source,new AttemptEvidence(failed,Reason.valueOf(r.getString("reason")),
                contact,r.getBoolean("courier_confirmed"),r.getTimestamp("failed_at").toInstant()),request,verified);
    }

    Optional<Receipt> original(FailureInput input) {
        var release=input.release();
        return jdbc.query("""
                SELECT a.*,s.movement_id,s.custody_version,to_jsonb(a)->>'observation_note' note,
                       (to_jsonb(a)->>'proposed_at')::timestamptz proposal FROM orders.failed_delivery_attempt a
                JOIN orders.failed_delivery_source s ON s.id=a.source_id
                WHERE s.environment=? AND a.courier_id=? AND a.original_key=?
                """,(r,n)->{
            var actual=new Release(new Binding(id(r,"parcel_id"),id(r,"shipment_id")),
                    new Revision(id(r,"assignment_id"),r.getLong("assignment_version")),
                    id(r,"courier_id"),id(r,"movement_id"),r.getLong("custody_version"));
            var expected=new Revision(id(r,"source_id"),r.getLong("history_version")-1);
            if (!actual.equals(release) || !expected.equals(input.expectedHistory())
                    || input.completionVersion()!=r.getLong("completion_version")
                    || !input.reason().name().equals(r.getString("reason"))
                    || !input.contact().name().equals(r.getString("contact_outcome"))
                    || !input.site().name().equals(r.getString("site_verification"))
                    || !Objects.equals(input.note(),r.getString("note"))
                    || !Objects.equals(input.proposedAt(),r.getTimestamp("proposal")==null?null:r.getTimestamp("proposal").toInstant())
                    || input.courierConfirmed()!=r.getBoolean("courier_confirmed"))
                throw new IllegalArgumentException("IDEMPOTENCY_CONFLICT");
            return new Receipt(id(r,"receipt_id"),new Revision(id(r,"id"),1),
                    new Revision(expected.id(),expected.version()+1),r.getTimestamp("failed_at").toInstant());
        },environment,release.courierId(),input.originalKey()).stream().findFirst();
    }

    void append(FailureInput input,State current) {
        var release=input.release();
        int ordinal=current.evidence()==null?1:current.evidence().failure().confirmedAttempts()+1;
        var parameters=new ArrayList<Object>(List.of(input.originalKey(),input.expectedHistory().id(),
                release.binding().shipmentId(),release.binding().parcelId(),release.courierId(),release.assignment().id(),
                release.assignment().version(),ordinal,input.expectedHistory().version()+1,input.completionVersion(),
                input.reason().name(),input.contact().name(),input.site().name(),input.courierConfirmed()));
        // Preserve the V93/V99 statement for historical fixtures without the TEST extension.
        boolean details=input.note()!=null || input.proposedAt()!=null;
        if (details) {
            parameters.add(input.note());
            parameters.add(input.proposedAt()==null?null:Timestamp.from(input.proposedAt()));
        }
        jdbc.update("""
                INSERT INTO orders.failed_delivery_attempt(original_key,source_id,shipment_id,parcel_id,courier_id,
                  assignment_id,assignment_version,attempt_number,history_version,completion_version,reason,
                  contact_outcome,site_verification,courier_confirmed
                """ + (details?",observation_note,proposed_at":"") + ") VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?"
                + (details?",?,?":"") + ")",parameters.toArray());
    }

    // V74 writes its own POD and terminal rows. Only compare the immutable V93 history here,
    // including during beforeCommit after the successful delivery has staged those rows.
    record Completion(Release original, Revision history, UUID attempt, Revision decision,
                      Instant firstFailure, Instant approvedAt) {}

    Optional<Completion> completion(Release release) {
        var rows=jdbc.query("""
                SELECT s.id,s.assignment_id,s.assignment_version,a.id AS attempt,d.id AS decision,
                       a.failed_at,d.decided_at
                  FROM orders.failed_delivery_source s
                  LEFT JOIN orders.failed_delivery_attempt a ON a.source_id=s.id AND a.attempt_number=1
                  LEFT JOIN orders.failed_delivery_disposition d ON d.source_id=s.id AND d.attempt_id=a.id
                 WHERE s.environment=? AND s.parcel_id=? AND s.shipment_id=?
                   AND s.courier_id=? AND s.movement_id=? AND s.custody_version=?
                   AND s.policy_reference=? AND s.policy_version=?
                   AND NOT EXISTS (SELECT FROM orders.handback_request_item i WHERE i.source_id=s.id)
                   AND NOT EXISTS (SELECT FROM orders.failed_delivery_attempt later
                                    WHERE later.source_id=s.id AND later.attempt_number<>1)
                   AND (a.id IS NULL OR (a.history_version=2 AND a.courier_confirmed
                        AND a.assignment_id=s.assignment_id AND a.assignment_version=s.assignment_version
                        AND a.reason IN ('RECIPIENT_ABSENT','RECIPIENT_RESCHEDULED')
                        AND d.kind='REATTEMPT_APPROVED' AND d.revision=3 AND d.attempt_history=2
                        AND d.decided_at>=a.failed_at AND d.decided_at<a.failed_at+interval '24 hours'))
                """,(r,n)->{
            var original=new Release(release.binding(),new Revision(id(r,"assignment_id"),r.getLong("assignment_version")),
                    release.courierId(),release.movementId(),release.custodyVersion());
            UUID attempt=id(r,"attempt");
            return new Completion(original,new Revision(id(r,"id"),attempt==null ? 1 : 3),
                    attempt,attempt==null ? null : new Revision(id(r,"decision"),3),
                    attempt==null ? null : r.getTimestamp("failed_at").toInstant(),
                    attempt==null ? null : r.getTimestamp("decided_at").toInstant());
        },environment,release.binding().parcelId(),release.binding().shipmentId(),release.courierId(),
                release.movementId(),release.custodyVersion(),POLICY.reference(),POLICY.version());
        if (rows.size()!=1) return Optional.empty();
        var result=rows.getFirst();
        if (result.decision()==null ? !result.original().equals(release)
                : release.assignment().version()!=1 || result.original().assignment().id().equals(release.assignment().id()))
            return Optional.empty();
        return Optional.of(result);
    }
}
