package com.elogistic.backend.identity.internal.infrastructure;

import java.nio.file.*;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class FileCashierRosterTests {
    @TempDir Path directory;
    static final String DATABASE="argopost_admin_uat_123456abcdef";
    static final String RUNTIME="runtime_123456abcdef123456abcdef123456ab";
    static final String ROSTER="""
            {"schemaVersion":1,"revision":1,"database":"argopost_admin_uat_123456abcdef",
             "runtimeRole":"runtime_123456abcdef123456abcdef123456ab",
             "people":[{"accountId":"00000000-0000-0000-0000-000000000001","personId":"00000000-0000-0000-0000-000000000002"}],
             "memberships":[{"id":"00000000-0000-0000-0000-000000000003"}],"couriers":[]}
            """;
    private String digest(Path file)throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
    }
    @Test void installedSourceIsBoundToTheExactDatabaseRuntimeAndDigest()throws Exception {
        Path file=directory.resolve("roster.json");Files.writeString(file,ROSTER);
        assertEquals(1,FileCashierShiftPeople.read(file,digest(file),DATABASE,RUNTIME).get("revision").asLong());
        assertThrows(SecurityException.class,()->FileCashierShiftPeople.read(file,digest(file),"argopost_admin_uat_ffffffffffff",RUNTIME));
        assertThrows(SecurityException.class,()->FileCashierShiftPeople.read(file,digest(file),DATABASE,"runtime_ffffffffffffffffffffffffffffffff"));
        String pinned=digest(file);Files.writeString(file,ROSTER.replace("\"revision\":1","\"revision\":2"));
        assertThrows(SecurityException.class,()->FileCashierShiftPeople.read(file,pinned,DATABASE,RUNTIME));
        Files.delete(file);
        assertThrows(SecurityException.class,()->FileCashierShiftPeople.read(file,pinned,DATABASE,RUNTIME));
    }
    @Test void unknownFieldsDuplicateKeysAndMissingCoverageAreNotAccepted()throws Exception {
        Path file=directory.resolve("roster.json");
        for(String malformed:new String[]{ROSTER.replace("\"schemaVersion\":1","\"extra\":true,\"schemaVersion\":1"),
                ROSTER.replace("\"revision\":1","\"revision\":1,\"revision\":2"),
                ROSTER.replace("\"memberships\":[{\"id\":\"00000000-0000-0000-0000-000000000003\"}]","\"memberships\":[]")}) {
            Files.writeString(file,malformed);
            assertThrows(SecurityException.class,()->FileCashierShiftPeople.read(file,digest(file),DATABASE,RUNTIME));
        }
    }
}
