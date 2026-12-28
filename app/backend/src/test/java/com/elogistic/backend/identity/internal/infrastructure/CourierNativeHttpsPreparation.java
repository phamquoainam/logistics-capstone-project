package com.elogistic.backend.identity.internal.infrastructure;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.security.*;
import java.security.cert.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.*;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Source/Test TLS preparation only: no cohort, principal, grant, DB or HTTP listener. */
public final class CourierNativeHttpsPreparation implements AutoCloseable {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    final Path directory,descriptor,jar;
    final URI origin;final X509Certificate certificate;final String password;
    final Map<String,Object> metadata;private String phase="PREPARED";private Instant deadline;
    private CourierNativeHttpsPreparation(Path directory,URI origin,X509Certificate certificate,String password,Path jar,Map<String,Object> metadata){
        this.directory=directory;this.descriptor=directory.resolve("native-host-public-safe.json");this.origin=origin;this.certificate=certificate;this.password=password;this.jar=jar;this.metadata=Map.copyOf(metadata);
    }
    static String sha(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
    static String helperHash()throws Exception{
        var digest=MessageDigest.getInstance("SHA-256");
        for(Class<?> type:List.of(CourierCompletionCustomerNativeHttpsRuntime.class,CourierCompletionFullBackendProcess.class,CourierNativeHttpsHost.class,CourierNativeHttpsPreparation.class,LinehaulIncidentNativeHttpsRuntime.class,LinehaulIncidentNativeHttpsHost.class,CourierNativeIdentityControl.class,LinehaulIncidentReportPostgresCases.class,NetworkRegistryPostgresCases.class,S003CustomerBrowserRuntime.class,CourierNativeOpsWebHost.class,IdentityGrantApplicationTests.class,CourierNativeAuthOnlyFixture.class,CourierNativeAuthOnlyHttpsHost.class,CourierNativeAuthOnlyHttpsRuntime.class,LinehaulPlanningCommandPostgresCases.class,LinehaulIncidentHandlingNativeHttpsRuntime.class,
                WorkforceBrowserRuntime.class,WorkforceBrowserRuntime.Host.class,WorkforceHttpsRuntime.Host.class,
                LinehaulRerouteContextPostgresCases.class,LinehaulRoutedHandoverMainHttpsPostgresCases.class,
                RoutedLinehaulNativeHost.class,RoutedLinehaulNativeHost.Consumer.class,RoutedLinehaulNativeHost.TransportKeys.class,
                RoutedLinehaulNativeHost.TransportKeyReader.class,
                CourierNativeHttpsHost.LoadConsumer.class,CourierNativeHttpsHost.LoadReceipts.class,
                ReleasedCompletionCohortConsumer.NativeLoad.class,ReleasedCompletionCohortConsumer.ReleaseStep.class,
                DeliveryAssignmentNativePostgresCases.class,DeliveryAssignmentNativePostgresCases.AssignedCod.class,CourierNativeHttpsHost.RevocationConsumer.class,
                CurrentLegCommandPostgresCases.class,CurrentLegCommandPostgresCases.AfterReceiving.class,
                CurrentLegCommandPostgresCases.PriorOps.class,StationSortingCommandPostgresCases.class,
                CurrentLegCommandPostgresCases.NextLegClock.class,S003CustomerBrowserRuntime.CodIntakeHost.class,
                ReleasedCompletionCohortConsumer.RevocationLoad.class,
                NativeDeliveryRevocation.class,NativeDeliveryRevocation.Once.class,
                NativeCodStation.class, NativeCodStation.LoadOnly.class, NativeCodStation.FinalObserver.class,
                NativeCodStation.Row.class, NativeCodStation.Snapshot.class,
                StationReleaseWorkflowPostgresCases.class, StationReleaseWorkflowPostgresCases.Recover.class,
                StationReleaseWorkflowPostgresCases.Read.class,
                LinehaulOnwardFinalPostgresCases.class, LinehaulOnwardFinalPostgresCases.BrowserReceipt.class,
                S003CustomerBrowserRuntime.ExistingOpsPage.class, DestinationDeliveryPhysicalPostgresCases.class,
                NativeCodCohortProof.class, NativeCodCohortProof.Batch.class, NativeCodCohortProof.Device.class,
                NativeCodCohortProof.CollectionDevice.class, NativeCodCohortProof.Original.class,
                NativeCodCohortProof.Receipt.class, NativeCodCohortProof.Item.class,
                NativeCodCohortProof.Pair.class, NativeCodCohortProof.CollectionReference.class,
                NativeCodPreflight.class, NativeCodPreflight.Read.class,
                CurrentLegCommandPostgresCases.Scope.class,LinehaulReceivingCommandPostgresCases.class,
                NativeLoadOnly.class,NativeCollectionOnly.class,NativeCodFinalAcceptance.class,
                NativeCodFinalLease.class,NativeCodFinalLease.Binding.class,NativeCodFinalLease.Authority.class,
                NativeCodRemittance.class,NativeCodRemittance.Proof.class,
                NativeCounterDesk.class,NativeCounterWeb.class,FinanceHttpsRuntime.class,FinanceHttpsRuntime.Counter.class,
                FinanceHttpsRuntime.Settlement.class,BatchMerchantHttp.class,BatchMerchantHttp.Host.class,
                BatchFinanceHttp.class,BatchFinanceDuties.class,BatchReconciliationHttp.class,BatchSettlementHttp.class,
                MerchantStatementScopePostgresCases.class,com.elogistic.backend.identity.internal.web.RemittanceIssuerFixture.FinanceBrowserConfiguration.class,
                com.elogistic.backend.finance.internal.infrastructure.BatchSettlementCredit.class,
                com.elogistic.backend.finance.internal.infrastructure.BatchStatementChecks.class,
                com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage.class,
                Class.forName("com.elogistic.backend.finance.internal.infrastructure.BatchOpeningRegister"),
                com.elogistic.backend.finance.internal.infrastructure.EFinanceBusinessClockPostgresCases.class,
                IsolatedCashierShiftPeople.class,IsolatedCashierShiftPeople.Membership.class,
                Class.forName(NativeCodFinalLease.class.getName()+"$1"),
                com.elogistic.backend.workflow.internal.BusinessCodBrowserConfiguration.class,
                CourierCompletionWriterPostgresCases.class, StationReleaseNativePostgresCases.class,
                PickupNativeHttpsRuntime.class,PickupNativeHttpsRuntime.Assigned.class,PickupNativeHttpsRuntime.Journey.class,
                PickupNativeHttpsRuntime.Plan.class,PickupNativeHttpsRuntime.WebSteps.class)){
            byte[] name=type.getName().getBytes(java.nio.charset.StandardCharsets.UTF_8);digest.update(java.nio.ByteBuffer.allocate(4).putInt(name.length).array());digest.update(name);
            try(var in=type.getResourceAsStream(type.getName().substring(type.getPackageName().length()+1)+".class")){assertNotNull(in);byte[] bytes=in.readAllBytes();digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.length).array());digest.update(bytes);}
        }
        return HexFormat.of().formatHex(digest.digest());
    }
    static String sourceSha()throws Exception{
        var process=new ProcessBuilder("git","rev-parse","HEAD").redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try{assertTrue(process.waitFor(5,TimeUnit.SECONDS));assertEquals(0,process.exitValue());String value=new String(process.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).trim();assertTrue(value.matches("[a-f0-9]{40}"));return value;}
        finally{if(process.isAlive()){process.destroyForcibly();process.waitFor(5,TimeUnit.SECONDS);}}
    }
    private static void privateDirectory(Path path)throws Exception{
        Files.createDirectory(path);
        if(Files.getFileStore(path).supportsFileAttributeView("posix"))Files.setPosixFilePermissions(path,PosixFilePermissions.fromString("rwx------"));
        else if(Files.getFileStore(path).supportsFileAttributeView("acl")){
            var acl=Files.getFileAttributeView(path,AclFileAttributeView.class);var owner=Files.getOwner(path);
            acl.setAcl(List.of(AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(owner).setPermissions(EnumSet.allOf(AclEntryPermission.class)).setFlags(AclEntryFlag.DIRECTORY_INHERIT,AclEntryFlag.FILE_INHERIT).build()));
        }else throw new IllegalStateException("PRIVATE_PREPARATION_FILESYSTEM_REQUIRED");
    }
    static CourierNativeHttpsPreparation prepare(Path destination,Path packagedJar)throws Exception{
        Path parent=destination.toAbsolutePath().normalize().getParent().toRealPath();assertFalse(Files.isSymbolicLink(parent));Path directory=parent.resolve(destination.getFileName());privateDirectory(directory);
        byte[] entropy=new byte[32];new SecureRandom().nextBytes(entropy);String password;
        try{password=Base64.getUrlEncoder().withoutPadding().encodeToString(entropy);}finally{Arrays.fill(entropy,(byte)0);}
        X509Certificate leaf=com.elogistic.backend.workflow.internal.web.AdminBrowserRuntime.certificate(directory,password);
        int port;try(var socket=new ServerSocket()){socket.bind(new InetSocketAddress("127.0.0.1",0));port=socket.getLocalPort();}
        URI origin=URI.create("https://127.0.0.1:"+port);Path jar=packagedJar==null?null:packagedJar.toRealPath();
        var metadata=new LinkedHashMap<String,Object>();metadata.put("schemaVersion",1);metadata.put("environment","TEST");metadata.put("mode",jar==null?"SOURCE_TEST":"FULL_JAR");metadata.put("origin",origin.toString());
        metadata.put("certificatePemPath",directory.resolve("server-cert.pem").toString());metadata.put("certificateDerSha256",sha(leaf.getEncoded()));metadata.put("certificateNotBefore",leaf.getNotBefore().toInstant().toString());metadata.put("certificateNotAfter",leaf.getNotAfter().toInstant().toString());metadata.put("sourceSha",sourceSha());metadata.put("helperSha256",helperHash());if(jar!=null)metadata.put("jarSha256",sha(Files.readAllBytes(jar)));
        var prepared=new CourierNativeHttpsPreparation(directory,origin,leaf,password,jar,metadata);
        var handle=new Properties();handle.setProperty("password",password);handle.setProperty("origin",origin.toString());handle.setProperty("metadata",JSON.writeValueAsString(metadata));if(jar!=null)handle.setProperty("jar",jar.toString());
        try(var out=Files.newOutputStream(directory.resolve("handle-private.properties"),StandardOpenOption.CREATE_NEW)){handle.store(out,null);}
        prepared.write("PREPARED",null);return prepared;
    }
    Instant authorityEnd() {
        requireCurrent();
        if(deadline==null)throw new IllegalStateException("NATIVE_ORIGINAL_DEADLINE_REQUIRED");
        return deadline;
    }
    static CourierNativeHttpsPreparation forRun()throws Exception{
        return forRun(System.getProperty("test.pod.native-host-prepared",""));
    }

    static CourierNativeHttpsPreparation forRun(String configured)throws Exception{
        CourierNativeHttpsPreparation value;
        if(configured.isEmpty()){
            Path root=Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY"))).toRealPath();
            value=prepare(root.resolve("native-host-prepared-"+UUID.randomUUID()),Boolean.getBoolean("test.pod.full-application")?Path.of(Objects.requireNonNull(System.getProperty("test.pod.full-application-jar"))):null);
        }else value=load(Path.of(configured));
        assertEquals(Boolean.getBoolean("test.pod.full-application"),value.jar!=null,"Prepared mode cannot change after APK preparation");
        Files.createFile(value.directory.resolve("cohort-consumed.marker"));return value;
    }
    static CourierNativeHttpsPreparation load(Path directory)throws Exception{
        assertFalse(Files.isSymbolicLink(directory));directory=directory.toRealPath();Path handlePath=directory.resolve("handle-private.properties"),descriptor=directory.resolve("native-host-public-safe.json");
        for(Path path:List.of(handlePath,descriptor,directory.resolve("server.p12"),directory.resolve("server-cert.pem"))){assertFalse(Files.isSymbolicLink(path));assertTrue(Files.isRegularFile(path)&&Files.size(path)<65536);}
        var handle=new Properties();try(var in=Files.newInputStream(handlePath)){handle.load(in);}
        var json=JSON.readTree(Files.readString(descriptor));assertEquals(1,json.get("schemaVersion").asInt());assertEquals("PREPARED",json.get("phase").asString());assertTrue(json.get("authorityExpiresAt")==null||json.get("authorityExpiresAt").isNull());
        Map<String,Object> metadata=JSON.readValue(handle.getProperty("metadata"),new tools.jackson.core.type.TypeReference<Map<String,Object>>(){});
        assertEquals(sourceSha(),metadata.get("sourceSha"));assertEquals(helperHash(),metadata.get("helperSha256"));
        URI origin=URI.create(handle.getProperty("origin"));assertTrue(origin.toString().matches("https://127[.]0[.]0[.]1:[1-9][0-9]{0,4}"));assertEquals(origin.toString(),metadata.get("origin"));assertTrue(origin.getPort()<65536);
        X509Certificate leaf;try(var in=Files.newInputStream(directory.resolve("server-cert.pem"))){leaf=(X509Certificate)CertificateFactory.getInstance("X.509").generateCertificate(in);}leaf.checkValidity();assertEquals(sha(leaf.getEncoded()),metadata.get("certificateDerSha256"));
        Path jar=handle.getProperty("jar")==null?null:Path.of(handle.getProperty("jar")).toRealPath();if(jar!=null)assertEquals(sha(Files.readAllBytes(jar)),metadata.get("jarSha256"));
        assertEquals(directory.resolve("server-cert.pem").toString(),metadata.get("certificatePemPath"));assertEquals(jar==null?"SOURCE_TEST":"FULL_JAR",metadata.get("mode"));
        for(var entry:metadata.entrySet())assertEquals(JSON.valueToTree(entry.getValue()),json.get(entry.getKey()),"Prepared public binding cannot change");
        return new CourierNativeHttpsPreparation(directory,origin,leaf,handle.getProperty("password"),jar,metadata);
    }
    // Revalidate the original, consumed handle before the Dispatcher can create an assignment.
    synchronized void requirePreparedJar(Path configured, Instant until) throws Exception {
        assertEquals("PREPARED",phase);
        assertNotNull(jar);
        assertEquals(jar,configured.toRealPath());
        assertTrue(Files.isRegularFile(directory.resolve("cohort-consumed.marker"),LinkOption.NOFOLLOW_LINKS));
        var current=load(directory);
        assertEquals(metadata,current.metadata);
        assertEquals(jar,current.jar);
        assertEquals(origin,current.origin);
        assertTrue(Instant.now().isBefore(until),"ORIGINAL_COHORT_AUTHORITY_EXPIRED");
    }

    synchronized void ready(Instant actualAuthorityUntil)throws Exception{
        assertEquals("PREPARED",phase);Objects.requireNonNull(actualAuthorityUntil);Instant until=actualAuthorityUntil.isBefore(certificate.getNotAfter().toInstant())?actualAuthorityUntil:certificate.getNotAfter().toInstant();
        assertTrue(Instant.now().isBefore(until),"Original cohort authority already expired; never issue a new lease");deadline=until;write("READY",until);phase="READY";
    }
    synchronized void requireCurrent(){if(!"READY".equals(phase)||deadline==null||!Instant.now().isBefore(deadline))throw new IllegalStateException("NATIVE_TEST_HOST_CLOSED_OR_EXPIRED");}
    private void write(String phase,Instant authorityUntil)throws Exception{
        var values=new LinkedHashMap<String,Object>(metadata);values.put("phase",phase);values.put("authorityExpiresAt",authorityUntil==null?null:authorityUntil.toString());
        Path temporary=Files.createTempFile(directory,"native-descriptor-",".tmp");try{Files.writeString(temporary,JSON.writeValueAsString(values));try{Files.move(temporary,descriptor,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}catch(AtomicMoveNotSupportedException unavailable){Files.move(temporary,descriptor,StandardCopyOption.REPLACE_EXISTING);}}finally{Files.deleteIfExists(temporary);}
    }
    /** Server possession of the EXISTING owned Source/Test key, never a new issuer/trust-all client. */
    SSLContext serverTls()throws Exception{
        certificate.checkValidity();char[] secret=password.toCharArray();
        try{
            var keys=KeyStore.getInstance("PKCS12");try(var input=Files.newInputStream(directory.resolve("server.p12"))){keys.load(input,secret);}
            var managers=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());managers.init(keys,secret);
            var context=SSLContext.getInstance("TLS");context.init(managers.getKeyManagers(),null,new SecureRandom());return context;
        }finally{Arrays.fill(secret,(char)0);}
    }
    SSLContext tls()throws Exception{var trust=KeyStore.getInstance(KeyStore.getDefaultType());trust.load(null,null);trust.setCertificateEntry("original-native-host",certificate);var managers=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());managers.init(trust);var tls=SSLContext.getInstance("TLS");tls.init(null,managers.getTrustManagers(),new SecureRandom());return tls;}
    @Override public synchronized void close()throws Exception{if("CLOSED".equals(phase))return;try{write("CLOSED",deadline);}finally{phase="CLOSED";Files.deleteIfExists(directory.resolve("handle-private.properties"));Files.deleteIfExists(directory.resolve("server.p12"));}}
    @Override public String toString(){return "NativeHttpsPreparation[redacted]";}
    /** Run before cohort creation/build; this command creates no business authority. */
    public static void main(String[] args)throws Exception{
        if(args.length!=2||!"prepare".equals(args[0]))throw new IllegalArgumentException("Expected prepare <new-owned-directory>");
        Path jar=Boolean.getBoolean("test.pod.full-application")?Path.of(Objects.requireNonNull(System.getProperty("test.pod.full-application-jar"))):null;
        var value=prepare(Path.of(args[1]),jar);System.out.println("PREPARED_DESCRIPTOR "+value.descriptor);
    }
}
