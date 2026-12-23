package com.elogistic.backend.identity.internal.infrastructure;

import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Pinned immutable synthetic roster. No IAM grants, fixture server or mutable Workforce engine. */
public final class FileCashierShiftPeople extends LocalTestCashierShiftPeople {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    private final Path file;
    private final String expectedDigest;

    public FileCashierShiftPeople(DataSource source, Path file, String digest) {
        super(source);
        this.file = Objects.requireNonNull(file).toAbsolutePath().normalize();
        this.expectedDigest = digest;
        var jdbc = new JdbcTemplate(source);
        var binding = jdbc.queryForMap("SELECT current_database() AS database, current_user AS runtime");
        var root = read(file, digest, (String) binding.get("database"), (String) binding.get("runtime"));
        var people = new HashMap<UUID, UUID>();
        for (var row : root.get("people")) {
            fields(row, Set.of("accountId", "personId"));
            UUID account = uuid(row, "accountId"), person = uuid(row, "personId");
            if (people.putIfAbsent(account, person) != null) throw rosterDenied();
        }
        for (var row : root.get("couriers")) {
            fields(row, Set.of("accountId"));
            UUID account = uuid(row, "accountId");
            super.bindSubmitter(Objects.requireNonNull(people.get(account)), account);
        }
        for (var row : root.get("memberships")) {
            fields(row, Set.of("id", "revision", "accountId", "stationId", "role", "from", "until", "revoked"));
            UUID account = uuid(row, "accountId");
            if (!row.get("revision").isIntegralNumber() || !row.get("revoked").isBoolean()) throw rosterDenied();
            var member = new Membership(uuid(row,"id"), row.get("revision").asLong(), account,
                    uuid(row,"stationId"), Role.valueOf(row.get("role").asString()),
                    Instant.parse(row.get("from").asString()), Instant.parse(row.get("until").asString()),
                    row.get("revoked").asBoolean());
            super.append(Objects.requireNonNull(people.get(account)), member);
        }
        sourceCurrent();
    }

    /** Explicit installation changes require stop, a new pinned revision and restart. */
    @Override public void append(UUID person, Membership member) { throw rosterDenied(); }
    @Override public void bindSubmitter(UUID person, UUID courier) { throw rosterDenied(); }
    @Override public void withdrawSubmitter(UUID courier) { throw rosterDenied(); }

    @Override protected void sourceCurrent() {
        bytes(file, expectedDigest);
    }

    static JsonNode read(Path file, String digest, String database, String runtime) {
        try {
            var root = JSON.readTree(bytes(file, digest));
            fields(root, Set.of("schemaVersion", "revision", "database", "runtimeRole", "people", "memberships", "couriers"));
            if (!root.get("schemaVersion").isIntegralNumber() || root.get("schemaVersion").asLong()!=1
                    || !root.get("revision").isIntegralNumber() || root.get("revision").asLong()<1
                    || !database.matches("argopost_admin_uat_[a-f0-9]{12}")
                    || !runtime.matches("runtime_[a-f0-9]{32}")
                    || !database.equals(root.get("database").asString())
                    || !runtime.equals(root.get("runtimeRole").asString())) throw rosterDenied();
            for (String name : List.of("people","memberships","couriers"))
                if (!root.get(name).isArray() || root.get(name).size()>128) throw rosterDenied();
            if (root.get("people").isEmpty() || root.get("memberships").isEmpty()) throw rosterDenied();
            return root;
        } catch (RuntimeException failure) { throw rosterDenied(); }
    }

    private static byte[] bytes(Path file, String digest) {
        try {
            if (digest==null || !digest.matches("[a-f0-9]{64}") || Files.isSymbolicLink(file)
                    || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file)>65536)
                throw rosterDenied();
            byte[] bytes = Files.readAllBytes(file);
            if (bytes.length>65536 || !MessageDigest.isEqual(HexFormat.of().parseHex(digest),
                    MessageDigest.getInstance("SHA-256").digest(bytes))) throw rosterDenied();
            return bytes;
        } catch (Exception failure) { throw rosterDenied(); }
    }
    private static UUID uuid(JsonNode row, String name) {
        if (!row.get(name).isString()) throw rosterDenied();
        UUID id = UUID.fromString(row.get(name).asString());
        if (id.equals(new UUID(0,0)) || !id.toString().equals(row.get(name).asString())) throw rosterDenied();
        return id;
    }
    private static void fields(JsonNode value, Set<String> names) {
        if (value==null || !value.isObject() || !value.propertyNames().equals(names)) throw rosterDenied();
    }
    private static SecurityException rosterDenied() { return new SecurityException("CASHIER_ROSTER_UNAVAILABLE"); }
}
