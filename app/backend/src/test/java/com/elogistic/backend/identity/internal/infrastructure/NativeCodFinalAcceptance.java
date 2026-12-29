package com.elogistic.backend.identity.internal.infrastructure;

import java.nio.file.*;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Explicit operator selector only. Never included in the assignment-only suite. */
@Tag("task-c")
final class NativeCodFinalAcceptance {
    private static final Set<Integer> EXCLUDED=Set.of(5743,19443,19082,24443,26443,27443);

    // Count setup time too. Only the delegated three-receipt run has a longer total budget.
    static Instant batchDeadline(Instant now) {
        boolean onePass=Boolean.getBoolean("test.bl501.one-pass");
        if(onePass){
            if(!Boolean.getBoolean("test.bl501.counter"))throw new IllegalStateException("BL501_COUNTER_REQUIRED");
            requireCounterBatch(Boolean.getBoolean("test.bl501.assignments"),System.getProperty("test.bl501.device"),
                    Boolean.getBoolean("test.e.business-clock"));
        }
        return batchDeadline(now,onePass);
    }

    static Instant batchDeadline(Instant now,boolean onePass) {
        var start=Instant.ofEpochMilli(java.lang.management.ManagementFactory.getRuntimeMXBean().getStartTime());
        var end=start.plusSeconds(onePass?1500:900);
        if(now.isBefore(start) || !now.isBefore(end))throw new IllegalStateException("BL501_OUTSIDE_ORIGINAL_WINDOW");
        return end;
    }

    // BL501-END-TO-END-1 leaves the original 1500-second Android/counter path unchanged.
    // Derive this once at the counter handoff, before inviting the first Finance actor.
    static Instant financeEnd(Instant from,Instant jvmStart) {
        if(from.isBefore(jvmStart) || !from.isBefore(jvmStart.plusSeconds(1500)))
            throw new IllegalStateException("BL501_COUNTER_HANDOFF_EXPIRED");
        return from.plusSeconds(900).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    }

    static boolean financeRequested() {
        var option=System.getProperty("test.bl501.finance");
        if(option==null)return false;
        if(!"BL501-END-TO-END-1".equals(option) || !Boolean.getBoolean("test.bl501.one-pass")
                || !Boolean.getBoolean("test.bl501.counter")
                || !"OWNER_DELEGATED_WEB_UI".equals(System.getenv("E_WEB_OPERATOR")))
            throw new IllegalStateException("BL501_FINANCE_SCOPE_REQUIRED");
        requireCounterBatch(Boolean.getBoolean("test.bl501.assignments"),System.getProperty("test.bl501.device"),
                Boolean.getBoolean("test.e.business-clock"));
        return true;
    }

    static void preflight(String consent,String av,int port,boolean full) {
        if(!"E_FINAL_SINGLE".equals(consent))throw new IllegalStateException("E_ISOLATED_CONFIG_REQUIRED");
        requirePorts(av,port,full);
    }
    private static void requirePorts(String av,int port,boolean full) {
        if(!full || !av.matches("[1-9][0-9]{0,4}")
                || port<=0 || port>65535 || EXCLUDED.contains(port) || EXCLUDED.contains(Integer.parseInt(av))
                || Integer.parseInt(av)>65535 || Integer.parseInt(av)==port)
            throw new IllegalStateException("E_ISOLATED_CONFIG_REQUIRED");
    }

    /** Android delegation does not authorize the FIN-03 Web confirmations. */
    static void requireOperators(String manual,String android,String web) {
        boolean present="PRESENT_E_FIN02_FIN03".equals(manual) && android==null && web==null;
        boolean delegated=manual==null && "OWNER_DELEGATED".equals(android)
                && "PRESENT_FIN03_WEB".equals(web);
        if(!present && !delegated)throw new IllegalStateException("E_OPERATOR_SCOPE_REQUIRED");
    }

    @Test void originalPairThroughNativeCollection() throws Exception {
        requireOperators(System.getenv("E_MANUAL_OPERATOR"),System.getenv("E_ANDROID_OPERATOR"),
                System.getenv("E_WEB_OPERATOR"));
        assertNull(System.getenv("E_COUNTER_CHECK"));
        NativeCounterWeb.validated("E_COUNTER_OPERATOR");
        NativeCounterWeb.validated("E_COUNTER_INDEX");
        assertTrue(System.getenv("E_COUNTER_ASSETS_SHA256").matches("[a-fA-F0-9]{64}"));
        String path=System.getProperty("test.pod.native-host-prepared","");
        assertFalse(path.isBlank());
        var controller=Path.of(System.getenv("CUR06_NATIVE_CONTROLLER")).toRealPath();
        var home=controller.getParent();
        assertEquals("load_entry.py",controller.getFileName().toString());
        assertEquals(home.resolve("counter_login.py"),NativeCounterWeb.validated("E_COUNTER_LOGIN"));
        for(String file:java.util.List.of("load_entry.py","collection_entry.py","load-observer-private.cjs",
                "apk-qualified-safe.json","metro-owner-safe.json"))
            assertTrue(Files.isRegularFile(home.resolve(file),LinkOption.NOFOLLOW_LINKS));
        var check=CourierNativeHttpsPreparation.load(Path.of(path));
        preflight(System.getProperty("test.pod.final-mode",""),System.getProperty("test.pod.real-av-port",""),
                check.origin.getPort(),Boolean.getBoolean("test.pod.full-application"));
        requireApk(home,check);
        try(var prepared=CourierNativeHttpsPreparation.forRun(path)){
            Files.createFile(home.resolve("e-final-single-consumed.marker"));
            IdentityGrantApplicationTests.withFinalCodHost(prepared);
        }
    }

    static void requireCounterBatch(boolean assignments,String device,boolean businessClock){
        if(!assignments || !"BL501_THREE".equals(device) || businessClock)
            throw new IllegalStateException("BL501_ORIGINAL_DEVICE_REQUIRED");
    }

    static CourierNativeHttpsPreparation prepareBatch() throws Exception {
        financeRequested();
        assertEquals("OWNER_DELEGATED",System.getenv("E_ANDROID_OPERATOR"));
        assertEquals("BL501_THREE",System.getProperty("test.bl501.device"));
        assertTrue(Boolean.getBoolean("test.bl501.courier-reads") && Boolean.getBoolean("test.bl501.release-web"));
        assertEquals("",System.getProperty("test.pod.final-mode",""));
        var controller=NativeCounterWeb.validated("CUR06_NATIVE_CONTROLLER");
        assertEquals("load_entry.py",controller.getFileName().toString());
        NativeCounterWeb.validated("BL501_COLLECTION_ENTRY");
        var home=controller.getParent();
        if(Boolean.getBoolean("test.bl501.counter")){
            assertFalse(Boolean.getBoolean("test.e.business-clock"));
            var web=System.getenv("E_WEB_OPERATOR");
            if("OWNER_DELEGATED_WEB_UI".equals(web)){
                var authorization=NativeCounterWeb.validated("E_WEB_GUI_AUTHORIZATION");
                var actions=NativeCounterWeb.validated("E_WEB_GUI_ACTIONS");
                assertEquals(authorization.resolveSibling("e-web-agent-actions.cjs"),actions);
                requireBatchDelegation(System.getenv("E_MANUAL_OPERATOR"),System.getenv("E_ANDROID_OPERATOR"),
                        Files.readString(authorization),System.getenv("E_APPROVED_PROPOSAL_SHA256"),
                        System.getenv("E_WEB_GUI_ACTIONS_SHA256"),System.getenv("ARGOPOST_NATIVE_TEST_SOURCE_SHA"));
                if(financeRequested()) {
                    if(Boolean.getBoolean("test.bl501.merchant-web"))NativeCounterWeb.validated("BL501_MERCHANT_OPERATOR");
                    var record=JsonMapper.builder().build().readTree(Files.readString(authorization));
                    assertEquals("BL501-END-TO-END-1",record.required("continuation").asString());
                    assertEquals(2700,record.required("jvmLimitSeconds").intValue());
                    assertEquals(900,record.required("financeLimitSeconds").intValue());
                    assertEquals(6,record.required("financeActors").intValue());
                    var opening=NativeCounterWeb.validated("BL501_OPENING_REGISTER");
                    try(var original=NativeCodFinalAcceptance.class.getResourceAsStream("/bl501-opening.csv")){
                        assertNotNull(original);
                        assertTrue(java.util.Arrays.equals(original.readAllBytes(),Files.readAllBytes(opening)));
                    }
                    assertEquals(record.required("openingSha256").stringValue(),System.getenv("BL501_OPENING_REGISTER_SHA256"));
                }
            }else requireOperators(System.getenv("E_MANUAL_OPERATOR"),System.getenv("E_ANDROID_OPERATOR"),web);
            assertNull(System.getenv("E_COUNTER_CHECK"));
            NativeCounterWeb.validated("E_COUNTER_OPERATOR");
            NativeCounterWeb.validated("E_COUNTER_INDEX");
            assertTrue(System.getenv("E_COUNTER_ASSETS_SHA256").matches("[a-fA-F0-9]{64}"));
            assertEquals(home.resolve("counter_login.py"),NativeCounterWeb.validated("E_COUNTER_LOGIN"));
        }
        var prepared=home.resolve("prepared");
        var check=CourierNativeHttpsPreparation.load(prepared);
        requireApk(home,check);
        String av=System.getProperty("test.pod.real-av-port","");
        requirePorts(av,check.origin.getPort(),Boolean.getBoolean("test.pod.full-application"));
        return CourierNativeHttpsPreparation.forRun(prepared.toString());
    }

    static void requireBatchDelegation(String manual,String android,String json,String proposal,String actions,String source){
        var record=JsonMapper.builder().build().readTree(json);
        if(manual!=null || !"OWNER_DELEGATED".equals(android)
                || !"OWNER_DELEGATED_WEB_UI".equals(record.path("mode").asString(""))
                || !record.path("approved").isBoolean() || !record.path("approved").asBoolean()
                || !"BL501_THREE".equals(record.path("scope").asString(""))
                || proposal==null || !proposal.matches("[a-f0-9]{64}") || !proposal.equals(record.path("proposalSha256").asString(""))
                || actions==null || !actions.matches("[a-f0-9]{64}") || !actions.equals(record.path("actionsSha256").asString(""))
                || source==null || !source.matches("[a-f0-9]{40}") || !source.equals(record.path("source").asString("")))
            throw new IllegalStateException("BL501_WEB_DELEGATION_REQUIRED");
    }

    private static void requireApk(Path home,CourierNativeHttpsPreparation check) throws Exception {
        assertEquals(home.resolve("prepared"),check.directory);
        assertEquals(check.descriptor,Path.of(System.getenv("ARGOPOST_NATIVE_TEST_DESCRIPTOR")).toRealPath());
        assertEquals(check.jar,Path.of(System.getProperty("test.pod.full-application-jar")).toRealPath());
        var apk=JsonMapper.builder().build().readTree(Files.readString(home.resolve("apk-qualified-safe.json")));
        assertEquals(check.metadata.get("sourceSha"),apk.required("source").asString());
        assertEquals(check.metadata.get("origin"),apk.required("origin").asString());
        assertEquals(check.metadata.get("helperSha256"),apk.required("helperSha256").asString());
        assertEquals(check.metadata.get("jarSha256"),apk.required("jarSha256").asString());
        assertEquals(check.metadata.get("certificateDerSha256"),apk.required("exactPackagedLeafDerSha256").asString());
        assertTrue(apk.required("sha256").asString().matches("[a-f0-9]{64}"));
    }
}
