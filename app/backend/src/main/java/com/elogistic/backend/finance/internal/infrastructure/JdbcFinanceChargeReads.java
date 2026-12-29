package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.FinanceChargeReads;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static com.elogistic.backend.finance.api.FinanceChargeReads.Code.*;
import static com.elogistic.backend.finance.api.FinanceChargeReads.invalid;

/** Filters genuine Finance ownership before keyset paging; no foreign-domain SQL or financial writes. */
public final class JdbcFinanceChargeReads implements FinanceChargeReads {
    private static final String COLUMNS = "id,owner_type,organization_id,facility_id,shipment_id,quote_id,"
        + "amount_vnd,currency,state,payer,method,policy_version,created_at";
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final boolean enabled;
    private final JdbcSettlementHistory history;

    public JdbcFinanceChargeReads(DataSource source, boolean enabled) {
        this(source, enabled, null);
    }
    public JdbcFinanceChargeReads(DataSource source, boolean enabled, JdbcSettlementHistory history) {
        this.history = history;
        this.source = Objects.requireNonNull(source);
        this.jdbc = new JdbcTemplate(source);
        this.enabled = enabled;
    }
    private Object current(Access access) {
        if (!enabled || access == null || !TransactionSynchronizationManager.isActualTransactionActive()
                || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw new Failure(SERVICE_UNAVAILABLE);
        Object resource = holder;
        access.requireCurrent(resource);
        return resource;
    }
    private record Predicate(String sql, List<Object> args, Set<Scope> scopes) {}
    private Predicate authorized(Access access) {
        Set<Scope> scopes = Set.copyOf(access.scopes());
        if (scopes.size() > 128) throw new Failure(AUTHORITY_REQUIRED);
        List<String> clauses = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        for (Scope scope : scopes.stream().sorted(Comparator.comparing(s -> s.kind() + ":" + s.id() + ":" + s.organizationId())).toList()) {
            switch (scope.kind()) {
                case ORGANIZATION -> { clauses.add("(owner_type='BUSINESS' AND organization_id=?)"); args.add(scope.id()); }
                case PERSONAL_OBLIGATION -> { clauses.add("(owner_type='PERSONAL' AND id=?)"); args.add(scope.id()); }
                case BUSINESS_OBLIGATION -> { clauses.add("(owner_type='BUSINESS' AND id=?)"); args.add(scope.id()); }
                case FACILITY -> {
                    clauses.add("(owner_type='BUSINESS' AND organization_id=? AND facility_id=?)");
                    args.add(scope.organizationId()); args.add(scope.id());
                }
            }
        }
        if (clauses.isEmpty()) throw new Failure(AUTHORITY_REQUIRED);
        return new Predicate("(" + String.join(" OR ", clauses) + ")", args, scopes);
    }
    private void require(Access access, Set<Scope> scopes, Charge charge) {
        Scope exact = new Scope("PERSONAL".equals(charge.ownerType()) ? Kind.PERSONAL_OBLIGATION : Kind.BUSINESS_OBLIGATION, charge.id());
        if (scopes.contains(exact)) { access.require(charge); return; }
        if ("BUSINESS".equals(charge.ownerType()) && charge.organizationId() != null) {
            Scope org = new Scope(Kind.ORGANIZATION, charge.organizationId());
            if (scopes.contains(org)) { access.require(charge); return; }
            if (charge.facilityId() != null && scopes.contains(new Scope(Kind.FACILITY,charge.facilityId(),charge.organizationId()))) {
                access.require(charge); return;
            }
        }
        throw new Failure(RESOURCE_NOT_FOUND);
    }
    private static Charge row(ResultSet r, int ignored) throws SQLException {
        String owner = r.getString("owner_type");
        UUID org = r.getObject("organization_id", UUID.class), facility = r.getObject("facility_id", UUID.class);
        long amount = r.getLong("amount_vnd");
        if (!Set.of("PERSONAL", "BUSINESS").contains(owner) || amount < 1
                || !"VND".equals(r.getString("currency")) || !"UNPAID".equals(r.getString("state"))
                || !"SENDER".equals(r.getString("payer")) || !"CASH_ON_HANDOVER".equals(r.getString("method"))
                || ("PERSONAL".equals(owner) ? org != null || facility != null : org == null)
                || !("PERSONAL".equals(owner) ? "BR13-LOCAL-PILOT-01" : "BR13-BUSINESS-LOCAL-01").equals(r.getString("policy_version")))
            throw new Failure(SERVICE_UNAVAILABLE);
        return new Charge(r.getObject("id", UUID.class), owner, org, facility, r.getObject("shipment_id", UUID.class),
            r.getObject("quote_id", UUID.class), amount, r.getString("currency"), r.getString("state"),
            r.getString("payer"), r.getString("method"), r.getString("policy_version"), r.getTimestamp("created_at").toInstant());
    }
    @Override public Charge get(Access access, UUID id) {
        Object physical = current(access);
        if (id == null || id.equals(new UUID(0, 0))) throw invalid();
        Predicate predicate = authorized(access);
        List<Object> args = new ArrayList<>(predicate.args()); args.add(id);
        var rows = jdbc.query("SELECT " + COLUMNS + " FROM finance.pilot_shipping_obligation WHERE "
            + predicate.sql() + " AND id=?", JdbcFinanceChargeReads::row, args.toArray());
        if (rows.size() != 1) throw new Failure(RESOURCE_NOT_FOUND);
        Charge charge = rows.getFirst(); require(access, predicate.scopes(), charge);
        access.requireCurrent(physical);
        return charge;
    }
    @Override public Optional<Balance> balance(Access access, UUID id, boolean cancelledBeforeService) {
        Charge charge = get(access, id);
        Object physical = current(access);
        // The old schema provides a booking snapshot only. Never invent a zero payment from UNPAID.
        Optional<Balance> reviewed = history == null || charge.organizationId() == null
            ? Optional.empty() : history.freightBalance(source, charge);
        if (cancelledBeforeService) {
            if (reviewed.isPresent()) throw new Failure(SERVICE_UNAVAILABLE);
            // The accepted pre-intake cancellation writer requires complete, unpaid source coverage.
            reviewed = Optional.of(new Balance(0, 0, 0, charge.amountVnd(), 0));
        }
        access.requireCurrent(physical);
        return reviewed;
    }
    @Override public Page list(Access access, Filter filter, String cursor) {
        Object physical = current(access);
        if (filter == null) throw invalid();
        Predicate predicate = authorized(access);
        String binding = binding(access, filter, predicate.scopes());
        List<Object> args = new ArrayList<>(predicate.args());
        StringBuilder where = new StringBuilder(predicate.sql());
        if (filter.shipmentId() != null) { where.append(" AND shipment_id=?"); args.add(filter.shipmentId()); }
        if (filter.ownerType() != null) { where.append(" AND owner_type=?"); args.add(filter.ownerType()); }
        if (filter.state() != null) { where.append(" AND state=?"); args.add(filter.state()); }
        if (filter.from() != null) { where.append(" AND created_at>=?"); args.add(Timestamp.from(filter.from())); }
        if (filter.until() != null) { where.append(" AND created_at<?"); args.add(Timestamp.from(filter.until())); }
        if (cursor != null) {
            Position position = position(cursor, binding);
            where.append(" AND (created_at>? OR (created_at=? AND id>?))");
            args.add(Timestamp.from(position.at())); args.add(Timestamp.from(position.at())); args.add(position.id());
        }
        args.add(filter.size() + 1);
        var found = jdbc.query("SELECT " + COLUMNS + " FROM finance.pilot_shipping_obligation WHERE " + where
            + " ORDER BY created_at,id LIMIT ?", JdbcFinanceChargeReads::row, args.toArray());
        // Also validate the look-ahead row: existence cannot disclose a row outside current authority.
        found.forEach(charge -> require(access, predicate.scopes(), charge));
        List<Charge> items = found.subList(0, Math.min(filter.size(), found.size()));
        String next = found.size() > filter.size() ? encode(binding, items.getLast()) : null;
        access.requireCurrent(physical);
        if (!binding.equals(binding(access, filter, authorized(access).scopes()))) throw new Failure(CURSOR_STALE);
        return new Page(items, next);
    }
    private record Position(Instant at, UUID id) {}
    private static Position position(String encoded, String binding) {
        try {
            if (encoded.length() > 512 || !encoded.matches("[A-Za-z0-9_-]+")) throw invalid();
            String decoded = new String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.UTF_8);
            String[] parts = decoded.split("\\|", -1);
            if (parts.length != 4 || !"1".equals(parts[0])) throw invalid();
            if (!MessageDigest.isEqual(parts[1].getBytes(StandardCharsets.US_ASCII), binding.getBytes(StandardCharsets.US_ASCII)))
                throw new Failure(CURSOR_STALE);
            Instant at = Instant.parse(parts[2]); UUID id = UUID.fromString(parts[3]);
            if (!id.toString().equals(parts[3]) || id.equals(new UUID(0, 0))
                    || !encoded.equals(Base64.getUrlEncoder().withoutPadding().encodeToString(decoded.getBytes(StandardCharsets.UTF_8)))) throw invalid();
            return new Position(at, id);
        } catch (IllegalArgumentException | java.time.DateTimeException malformed) { throw invalid(); }
    }
    private static String encode(String binding, Charge last) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(("1|" + binding + "|" + last.createdAt()
            + "|" + last.id()).getBytes(StandardCharsets.UTF_8));
    }
    private static String binding(Access access, Filter filter, Set<Scope> scopes) {
        String owner = access.cursorBinding();
        if (owner == null || owner.isBlank() || owner.length() > 1024) throw new Failure(AUTHORITY_REQUIRED);
        String value = owner + "|" + filter + "|" + scopes.stream().map(s -> s.kind() + ":" + s.id() + ":" + s.organizationId()).sorted().toList();
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException unavailable) { throw new IllegalStateException(unavailable); }
    }
}
