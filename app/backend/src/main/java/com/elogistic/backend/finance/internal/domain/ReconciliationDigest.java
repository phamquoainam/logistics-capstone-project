package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.api.CodReconciliationAccess.Assignment;
import com.elogistic.backend.finance.internal.domain.CodReconciliationDay.EvidenceTime;
import com.elogistic.backend.finance.internal.domain.ReconciliationSnapshot.Checks;
import com.elogistic.backend.finance.internal.domain.ReconciliationSnapshot.Entry;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

/** Versioned, length-prefixed fields. Never serialize record toString() or depend on Map order. */
final class ReconciliationDigest {
    private final MessageDigest hash;

    private ReconciliationDigest(String type) {
        try {
            hash = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        add("DEC-19/v1");
        add(type);
    }

    static ReconciliationDigest period(CodReconciliationDay day, Assignment authority) {
        var out = new ReconciliationDigest("period");
        out.add(day.date());
        out.add(day.zone().getId());
        out.add(day.start());
        out.add(day.cutoff());
        out.add(authority.actorId());
        out.add(authority.organizationId());
        out.add(authority.assignmentId());
        out.add(authority.version());
        return out;
    }

    void include(String evidenceDigest) {
        add(evidenceDigest);
    }

    String finish() {
        return HexFormat.of().formatHex(hash.digest());
    }

    private void add(Object value) {
        byte[] bytes = value.toString().getBytes(StandardCharsets.UTF_8);
        hash.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.length).array());
        hash.update(bytes);
    }

    private void time(EvidenceTime value) {
        add(value.occurredAt());
        add(value.recordedAt());
    }

    static String evidence(Entry entry, Checks proof, UUID cashier) {
        var out = new ReconciliationDigest("line");
        var due = entry.obligation();
        out.add(due.organization());
        out.add(due.shipment());
        out.add(due.id());
        out.add(due.expectedVnd());
        out.time(due.time());
        out.add(entry.result().name());
        out.add(proof.restriction().name());
        out.time(proof.clearance());
        out.add(proof.organizationReview().id());
        out.add(proof.obligationReview().id());
        out.add(proof.delivered().isPresent());
        proof.delivered().ifPresent(out::time);
        out.add(proof.parcels().size());
        for (var parcel : proof.parcels().stream().sorted().toList()) {
            out.add(parcel);
            out.add(proof.pods().containsKey(parcel));
            if (proof.pods().containsKey(parcel)) out.time(proof.pods().get(parcel));
        }
        out.add(entry.cash().isPresent());
        entry.cash().ifPresent(line -> {
            var cash = line.collection();
            out.add(cash.collection());
            out.add(cash.courier());
            out.add(cash.receivedVnd());
            out.time(cash.time());
            out.add(line.submission().isPresent());
            line.submission().ifPresent(request -> {
                out.add(request.request());
                out.add(request.declaredVnd());
                out.time(request.time());
            });
            out.add(line.count().isPresent());
            line.count().ifPresent(count -> {
                out.add(count.receipt());
                out.add(cashier);
                out.add(count.countedVnd());
                out.add(count.acceptedVnd());
                out.time(count.time());
                out.add(count.discrepancy().isPresent());
                count.discrepancy().ifPresent(out::add);
            });
        });
        entry.resolution().ifPresent(r -> {
            out.add("RESOLVED/v1");
            out.add(r.id());
            out.add(r.source());
            out.add(r.collection());
            out.add(r.first());
            out.add(r.second());
            out.add(r.correctionCashier());
            out.add(r.reviewer());
            out.add(r.difference());
            out.time(r.time());
        });
        return out.finish();
    }
}
