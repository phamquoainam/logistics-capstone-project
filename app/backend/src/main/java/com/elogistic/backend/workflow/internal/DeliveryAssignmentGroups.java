package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.Item;
import com.elogistic.backend.orders.api.StationParcelReads.Access;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;

/** Bind both methods of the same CodDispatchChecks at composition time.
 * Only an authoritative empty lookup keeps a shipment on the V1 restriction path. */
record DeliveryAssignmentGroups(BiFunction<Access, Binding, Optional<List<Binding>>> requiredGroup,
                                BiConsumer<Access, List<Binding>> requireComplete) {
    DeliveryAssignmentGroups {
        Objects.requireNonNull(requiredGroup);
        Objects.requireNonNull(requireComplete);
    }

    List<Item> check(Access access, List<Item> selected) {
        var shipments = new LinkedHashMap<UUID, List<Binding>>();
        var parcels = new HashSet<UUID>();
        for (var item : selected) {
            var binding = item.binding();
            if (!parcels.add(binding.parcelId())) throw unavailable();
            shipments.computeIfAbsent(binding.shipmentId(), ignored -> new ArrayList<>()).add(binding);
        }
        var cod = new HashSet<UUID>();
        for (var entries : shipments.values()) {
            var group = List.copyOf(entries);
            var anchor = group.getFirst();
            var required = scoped(access, List.of(anchor), proof -> requiredGroup.apply(proof, anchor));
            if (required == null) throw unavailable();
            if (required.isEmpty()) continue;
            var original = List.copyOf(required.get());
            if (original.isEmpty() || !original.contains(anchor)
                    || original.stream().anyMatch(b -> !anchor.shipmentId().equals(b.shipmentId()))
                    || new HashSet<>(original).size() != original.size()) throw unavailable();
            if (group.size() != original.size() || !new HashSet<>(group).containsAll(original))
                throw new DeliveryAssignments.Failure(DeliveryAssignments.Code.STATE_CONFLICT);
            scoped(access, group, proof -> {
                requireComplete.accept(proof, group);
                return null;
            });
            cod.add(anchor.shipmentId());
        }
        return selected.stream().filter(item -> !cod.contains(item.binding().shipmentId())).toList();
    }

    /** The provider must prove the actual resource and every requested binding.
     * The outer access pins the same native transaction across all shipments. */
    private static <T> T scoped(Access access, List<Binding> items, Function<Access, T> read) {
        var caller = Thread.currentThread();
        class Scope implements Access {
            final HashSet<Binding> checked = new HashSet<>();
            boolean live = true;
            Object holder;

            public void requireCurrent(Object actual) {
                if (!live || Thread.currentThread() != caller || actual == null
                        || holder != null && holder != actual) throw unavailable();
                access.requireCurrent(actual);
                holder = actual;
            }
            public void requireHeld(Binding binding) {
                if (!live || Thread.currentThread() != caller || holder == null || !items.contains(binding))
                    throw unavailable();
                access.requireHeld(binding);
                checked.add(binding);
            }
        }
        var scope = new Scope();
        try {
            var result = read.apply(scope);
            scope.requireCurrent(scope.holder);
            if (scope.checked.size() != items.size()) throw unavailable();
            return result;
        } catch (IllegalStateException sourceFailure) {
            throw unavailable();
        } finally {
            scope.live = false;
        }
    }

    private static DeliveryAssignments.Failure unavailable() {
        return new DeliveryAssignments.Failure(DeliveryAssignments.Code.ASSIGNMENT_UNAVAILABLE);
    }
}
