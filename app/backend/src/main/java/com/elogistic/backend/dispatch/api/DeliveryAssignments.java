package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.StationParcelReads;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/** Current assignment ownership. Assignment never establishes release or custody. */
public interface DeliveryAssignments {
    interface OpsAccess extends DestinationDeliveryFacts.Access {}
    interface CourierAccess extends LinehaulPlanning.CourierAccess {}

    enum State { ASSIGNED, REVOKED }
    enum Operation { CREATE, REASSIGN, REVOKE }

    /** Version of the eligible physical source observed at assignment time. */
    record Item(StationParcelReads.Binding binding, long custodyVersion) {
        public Item {
            Objects.requireNonNull(binding);
            id(binding.parcelId());
            id(binding.shipmentId());
            version(custodyVersion);
        }
    }

    /** Complete canonical load, independent of eligibility-page pagination. */
    record Assignment(UUID id, UUID siteId, UUID courierId, long version, State state,
                      List<Item> items, Instant createdAt, Instant updatedAt) {
        public Assignment {
            DeliveryAssignments.id(id);
            DeliveryAssignments.id(siteId);
            DeliveryAssignments.id(courierId);
            DeliveryAssignments.version(version);
            Objects.requireNonNull(state);
            items = exactSet(items);
            Objects.requireNonNull(createdAt);
            Objects.requireNonNull(updatedAt);
            if (updatedAt.isBefore(createdAt)) throw invalid();
        }
    }

    record Summary(UUID id, UUID siteId, UUID courierId, long version, State state,
                   long parcelCount, Instant updatedAt) {}
    record Page(List<Summary> items, UUID nextAfter) {
        public Page { items = List.copyOf(items); }
    }
    record Candidate(UUID id, String displayName) {
        public Candidate {
            DeliveryAssignments.id(id);
            if (displayName == null || displayName.isBlank() || displayName.length() > 160
                || displayName.chars().anyMatch(Character::isISOControl)) throw invalid();
        }
    }
    record CandidatesPage(List<Candidate> items, UUID nextAfter) {
        public CandidatesPage { items = List.copyOf(items); }
    }
    /** Scoped discovery only. A copied candidate never authorizes an assignment. */
    interface CandidatesView {
        CandidatesPage page();
        void requireCurrent(Object physicalTransactionResource);
    }
    record Receipt(UUID id, UUID assignmentId, UUID operationKey, Operation operation,
                   long committedVersion, Instant committedAt, boolean replayed) {}
    record Result(Assignment assignment, Receipt receipt) {}

    sealed interface Command permits Create, Reassign, Revoke {
        Operation operation();
    }
    record Create(UUID courierId, List<Item> items) implements Command {
        public Create {
            id(courierId);
            items = exactSet(items);
        }
        @Override public Operation operation() { return Operation.CREATE; }
    }
    record Reassign(UUID assignmentId, long expectedVersion, UUID courierId) implements Command {
        public Reassign {
            id(assignmentId);
            version(expectedVersion);
            id(courierId);
        }
        @Override public Operation operation() { return Operation.REASSIGN; }
    }
    record Revoke(UUID assignmentId, long expectedVersion) implements Command {
        public Revoke {
            id(assignmentId);
            version(expectedVersion);
        }
        @Override public Operation operation() { return Operation.REVOKE; }
    }

    /** Issued by the owning workflow while physical and Orders proofs
     * remain live on the original native transaction. It is never an HTTP DTO. */
    interface Eligibility {
        void requireCurrent(Object physicalTransactionResource);
        void requireItem(Item item);
    }

    /** Writer-selected complete set. Terminal locks precede assignment locks
     * acquired by commit. A replay requires current native scope, no new effect. */
    interface Pending {
        UUID siteId();
        UUID courierId();
        List<Item> items();
        Optional<Result> replay();
        void requireCurrent(Object physicalTransactionResource);
        /** Retain the native Identity population prefix before physical/Orders locks. */
        void stabilize();
        Result commit(Eligibility eligibility);
    }

    /** Current full load proof for Ops or its own assigned Courier. Private
     * assignment, permission and native checks remain active through commit. */
    interface View {
        Assignment assignment();
        void requireCurrent(Object physicalTransactionResource);
        void requireAssigned(StationParcelReads.Binding binding);
    }

    <T> T command(OpsAccess access, UUID siteId, UUID operationKey, Command command,
                  Function<Pending, T> work);
    Page list(OpsAccess access, UUID siteId, UUID after, int limit);
    default <T> T candidates(OpsAccess access, UUID siteId, UUID after, int limit,
                            Function<CandidatesView, T> work) {
        throw new Failure(Code.ASSIGNMENT_UNAVAILABLE);
    }
    <T> T detail(OpsAccess access, UUID siteId, UUID assignmentId, Function<View, T> work);
    Page courierList(CourierAccess access, UUID after, int limit);
    <T> T courierDetail(CourierAccess access, UUID assignmentId, Function<View, T> work);

    enum Code {
        VALIDATION_FAILED, AUTHORITY_REQUIRED, RESOURCE_NOT_FOUND,
        PRECONDITION_STALE, STATE_CONFLICT, IDEMPOTENCY_CONFLICT, ASSIGNMENT_UNAVAILABLE
    }
    final class Failure extends RuntimeException {
        private final Code code;
        public Failure(Code code) { super(code.name()); this.code = code; }
        public Code code() { return code; }
    }

    private static List<Item> exactSet(List<Item> supplied) {
        var items = List.copyOf(supplied);
        var parcels = new HashSet<UUID>();
        if (items.isEmpty() || items.stream().anyMatch(item -> !parcels.add(item.binding().parcelId()))) {
            throw invalid();
        }
        return items;
    }
    private static void id(UUID value) {
        if (value == null || value.equals(new UUID(0, 0))) throw invalid();
    }
    private static void version(long value) {
        if (value < 1 || value > 9007199254740991L) throw invalid();
    }
    private static Failure invalid() { return new Failure(Code.VALIDATION_FAILED); }
}
