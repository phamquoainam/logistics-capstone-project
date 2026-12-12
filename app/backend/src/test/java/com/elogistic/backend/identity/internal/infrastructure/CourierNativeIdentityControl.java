package com.elogistic.backend.identity.internal.infrastructure;

import java.nio.file.*;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Test-only owner-thread bridge. Never a Main provider, DB handle, issuer or regrant capability. */
final class CourierNativeIdentityControl implements AutoCloseable {
    @FunctionalInterface interface Reader { Snapshot read()throws Exception; }
    @FunctionalInterface interface Customer { CustomerInput read()throws Exception; }
    @FunctionalInterface interface Revoker { UUID revoke()throws Exception; }
    private record CustomerSecret(int schemaVersion,String kind,UUID accountId,String login,String password){}
    record CustomerInput(UUID accountId,CourierNativeHttpsHost.Credentials credentials){@Override public String toString(){return "CustomerControlInput[redacted]";}}
    record Grant(UUID id,UUID siteId,String permission,String state,long version,Instant effectiveFrom,Instant effectiveTo){}
    record Session(UUID id,long securityVersion,Instant createdAt,Instant absoluteExpiresAt,Instant idleExpiresAt,Instant revokedAt){}
    record Refresh(UUID id,UUID sessionId,Instant expiresAt,Instant revokedAt){}
    record Snapshot(Instant observedAt,UUID accountId,long accountVersion,long securityVersion,String accountState,
        String principalPurpose,String principalState,String environment,boolean credentialPresent,boolean emailVerified,
        List<Grant> grants,List<Session> sessions,List<Refresh> refreshes,UUID scopeRevocationKey){
        Snapshot{grants=List.copyOf(grants);sessions=List.copyOf(sessions);refreshes=List.copyOf(refreshes);}
    }
    record Revocation(UUID operationKey,UUID assignmentId,Snapshot before,Snapshot after){}
    private final Thread owner=Thread.currentThread();private final UUID driver,assignment;private final Instant originalUntil;
    private Reader reader;private Customer customer;private Revoker revoker;private Revocation result;private boolean closed;
    CourierNativeIdentityControl(UUID driver,UUID assignment,Instant originalUntil,Reader reader,Customer customer,Revoker revoker){
        this.driver=Objects.requireNonNull(driver);this.assignment=Objects.requireNonNull(assignment);this.originalUntil=Objects.requireNonNull(originalUntil);
        this.reader=Objects.requireNonNull(reader);this.customer=Objects.requireNonNull(customer);this.revoker=Objects.requireNonNull(revoker);
    }
    static CourierNativeIdentityControl owned(AdminOnboardingPostgresFixture fixture,UUID driver,UUID assignment,Instant originalUntil,Revoker revoker){
        Objects.requireNonNull(fixture);
        return new CourierNativeIdentityControl(driver,assignment,originalUntil,()->read(fixture,driver,assignment),()->{
            var credentials=S003CustomerBrowserRuntime.operationsCustomerControlCredentials();UUID customer;
            try(var c=fixture.database().migrationConnection()){
                c.setAutoCommit(false);c.setReadOnly(true);try(var s=c.createStatement()){s.execute("SET LOCAL ROLE "+fixture.database().owner());}
                try(var q=c.prepareStatement("SELECT a.id FROM identity.customer_identifier i JOIN identity.user_account a ON a.id=i.account_id WHERE i.exact_email=? AND i.status='ACTIVE' AND a.status='ACTIVE' AND a.email_verified AND a.password_hash IS NOT NULL AND NOT EXISTS(SELECT 1 FROM identity.local_staff_principal p WHERE p.account_id=a.id)")){
                    q.setString(1,credentials.login());try(var r=q.executeQuery()){assertTrue(r.next(),"EXISTING_VERIFIED_CUSTOMER_CONTROL_REQUIRED");customer=r.getObject(1,UUID.class);assertFalse(r.next());assertNotEquals(driver,customer);}
                }c.commit();
            }
            Path privateDir=Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY"))).toAbsolutePath().normalize();
            if(!Files.isDirectory(privateDir,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(privateDir))throw new IllegalStateException("OWNED_PRIVATE_DIRECTORY_REQUIRED");
            // Existing Customer passwords are not JWTs or 43-character generated
            // values. Keep both existing registries strict; use a distinct typed
            // private input whose exact shape is validated by the same CI audit.
            rememberCustomer(privateDir,new CustomerSecret(1,"COURIER_M0_CUSTOMER_CONTROL",customer,credentials.login(),credentials.password()));
            return new CustomerInput(customer,credentials);
        },revoker);
    }
    private static final tools.jackson.databind.json.JsonMapper AUDIT=tools.jackson.databind.json.JsonMapper.builder()
        .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static IllegalStateException badAudit(){return new IllegalStateException("CUSTOMER_CONTROL_AUDIT_INVALID");}
    private static boolean privateText(String value,int min,int max){
        if(value==null||value.length()<min||value.length()>max)return false;
        int first=value.codePointAt(0),last=value.codePointBefore(value.length());
        return !Character.isWhitespace(first)&&!Character.isSpaceChar(first)&&!Character.isWhitespace(last)&&!Character.isSpaceChar(last)
            &&value.codePoints().noneMatch(c->c<32||c>=127&&c<=159);
    }
    private static CustomerSecret customerSecret(tools.jackson.databind.JsonNode value){
        if(value==null||!value.isObject()||!value.propertyNames().equals(Set.of("schemaVersion","kind","accountId","login","password"))
            ||!value.path("schemaVersion").isIntegralNumber()||value.path("schemaVersion").asLong()!=1
            ||!value.path("kind").isString()||!value.path("kind").asString().equals("COURIER_M0_CUSTOMER_CONTROL")
            ||!value.path("accountId").isString()||!value.path("accountId").asString().matches("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")
            ||!value.path("login").isString()||!value.path("password").isString())throw badAudit();
        UUID id=UUID.fromString(value.path("accountId").asString());String login=value.path("login").asString(),password=value.path("password").asString();
        if(id.equals(new UUID(0,0))||!privateText(login,3,254)||!login.contains("@")||!privateText(password,12,256))throw badAudit();
        return new CustomerSecret(1,"COURIER_M0_CUSTOMER_CONTROL",id,login,password);
    }
    /** Private audit input only. Keep all prior cohort credentials for the same
     * canonical leak scanner; a new cohort never overwrites an older identity. */
    private static synchronized void rememberCustomer(Path directory,CustomerSecret incoming)throws Exception{
        Path audit=directory.resolve("native-customer-control-secrets.json");var controls=new LinkedHashMap<UUID,CustomerSecret>();
        CustomerSecret next=customerSecret(AUDIT.valueToTree(incoming));
        if(Files.exists(audit,LinkOption.NOFOLLOW_LINKS)){
            if(!Files.isRegularFile(audit,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(audit)||Files.size(audit)>65536)throw badAudit();
            var tree=AUDIT.readTree(Files.readAllBytes(audit));List<tools.jackson.databind.JsonNode> records;
            if(tree!=null&&tree.isObject()&&tree.path("schemaVersion").isIntegralNumber()&&tree.path("schemaVersion").asLong()==1){
                if(Files.size(audit)>16384)throw badAudit();records=List.of(tree);
            }else{
                if(tree==null||!tree.isObject()||!tree.propertyNames().equals(Set.of("schemaVersion","kind","controls"))
                    ||!tree.path("schemaVersion").isIntegralNumber()||tree.path("schemaVersion").asLong()!=2
                    ||!tree.path("kind").isString()||!tree.path("kind").asString().equals("COURIER_M0_CUSTOMER_CONTROLS")
                    ||!tree.path("controls").isArray()||tree.path("controls").size()<1||tree.path("controls").size()>64)throw badAudit();
                records=java.util.stream.StreamSupport.stream(tree.path("controls").spliterator(),false).toList();
            }
            for(var record:records){var value=customerSecret(record);if(controls.putIfAbsent(value.accountId(),value)!=null)throw badAudit();}
        }
        CustomerSecret previous=controls.get(next.accountId());
        if(previous!=null){if(!previous.equals(next))throw new IllegalStateException("CUSTOMER_CONTROL_AUDIT_IDENTITY_CHANGED");return;}
        if(controls.size()>=64)throw badAudit();controls.put(next.accountId(),next);
        // Preserve legacy v1 bytes/shape for a single cohort. v2 is only the
        // bounded multi-cohort private registry; no Native/API wire changes.
        byte[] bytes=controls.size()==1?AUDIT.writeValueAsBytes(next):AUDIT.writeValueAsBytes(Map.of("schemaVersion",2,"kind","COURIER_M0_CUSTOMER_CONTROLS","controls",List.copyOf(controls.values())));
        if(bytes.length>65536)throw badAudit();
        Path temporary=Files.createTempFile(directory,"native-customer-audit-",".tmp");
        try{Files.write(temporary,bytes,StandardOpenOption.WRITE,StandardOpenOption.TRUNCATE_EXISTING,LinkOption.NOFOLLOW_LINKS);
            Files.move(temporary,audit,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{Files.deleteIfExists(temporary);}
    }
    private void current(){if(closed||Thread.currentThread()!=owner||!Instant.now().isBefore(originalUntil))throw new IllegalStateException("NATIVE_IDENTITY_CONTROL_CLOSED");}
    CustomerInput customer()throws Exception{current();CustomerInput c=customer.read();current();if(c==null||c.accountId()==null||c.accountId().equals(driver)||c.credentials()==null)throw new IllegalStateException("CUSTOMER_CONTROL_UNAVAILABLE");return c;}
    Snapshot snapshot()throws Exception{current();Snapshot s=reader.read();current();if(s==null||!driver.equals(s.accountId())||!"COURIER".equals(s.principalPurpose())||!"TEST".equals(s.environment()))throw new IllegalStateException("NATIVE_IDENTITY_SOURCE_UNAVAILABLE");return s;}
    Revocation revoke()throws Exception{
        current();if(result!=null)return result;Snapshot before=snapshot();
        Grant selected=before.grants().stream().filter(g->assignment.equals(g.id())).findFirst().orElseThrow();
        if(!"LINEHAUL_INCIDENT_REPORT".equals(selected.permission())||!"ACTIVE".equals(selected.state())||selected.effectiveTo().isBefore(originalUntil))throw new IllegalStateException("ORIGINAL_FINITE_GRANT_REQUIRED");
        if(before.sessions().stream().noneMatch(s->s.revokedAt()==null&&s.securityVersion()==before.securityVersion()&&s.absoluteExpiresAt().isAfter(before.observedAt())&&s.idleExpiresAt().isAfter(before.observedAt())))throw new IllegalStateException("OPEN_NATIVE_SESSION_REQUIRED");
        UUID key=Objects.requireNonNull(revoker.revoke());Snapshot after=snapshot();
        assertEquals(before.accountId(),after.accountId());assertEquals(before.accountVersion()+1,after.accountVersion());assertEquals(before.securityVersion()+1,after.securityVersion());
        assertEquals(before.accountState(),after.accountState());assertEquals(before.principalState(),after.principalState());assertEquals(key,after.scopeRevocationKey());
        var expected=new ArrayList<>(before.grants());int index=expected.indexOf(selected);expected.set(index,new Grant(selected.id(),selected.siteId(),selected.permission(),"REVOKED",selected.version()+1,selected.effectiveFrom(),selected.effectiveTo()));assertEquals(expected,after.grants(),"Only the original grant may change; exact expiry is retained");
        assertEquals(before.sessions().stream().map(Session::id).toList(),after.sessions().stream().map(Session::id).toList());
        assertTrue(after.sessions().stream().allMatch(s->s.revokedAt()!=null));assertTrue(after.refreshes().stream().allMatch(r->r.revokedAt()!=null));
        result=new Revocation(key,assignment,before,after);return result;
    }
    private static Snapshot read(AdminOnboardingPostgresFixture f,UUID driver,UUID assignment)throws Exception{
        try(var c=f.database().migrationConnection()){
            c.setAutoCommit(false);c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);c.setReadOnly(true);
            try(var s=c.createStatement()){s.execute("SET LOCAL ROLE "+f.database().owner());}
            Instant observed;try(var s=c.createStatement();var r=s.executeQuery("SELECT clock_timestamp()")){assertTrue(r.next());observed=r.getTimestamp(1).toInstant();}
            long version,security;String state,purpose,principal,environment;boolean credential,verified;
            try(var q=c.prepareStatement("SELECT a.version,a.auth_version,a.status,p.purpose,p.state,p.environment,a.password_hash IS NOT NULL,a.email_verified FROM identity.user_account a JOIN identity.local_staff_principal p ON p.account_id=a.id WHERE a.id=?")){
                q.setObject(1,driver);try(var r=q.executeQuery()){assertTrue(r.next());version=r.getLong(1);security=r.getLong(2);state=r.getString(3);purpose=r.getString(4);principal=r.getString(5);environment=r.getString(6);credential=r.getBoolean(7);verified=r.getBoolean(8);assertFalse(r.next());}
            }
            var grants=new ArrayList<Grant>();try(var q=c.prepareStatement("SELECT id,site_id,permission,state,version,effective_from,effective_to FROM dispatch.operational_site_assignment WHERE account_id=? ORDER BY id LIMIT 65")){
                q.setObject(1,driver);try(var r=q.executeQuery()){while(r.next())grants.add(new Grant(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getString(3),r.getString(4),r.getLong(5),r.getTimestamp(6).toInstant(),r.getTimestamp(7).toInstant()));}
            }assertTrue(grants.size()<=64,"EXACT_DRIVER_GRANT_BUDGET");
            var sessions=new ArrayList<Session>();try(var q=c.prepareStatement("SELECT id,auth_version,created_at,absolute_expires_at,idle_expires_at,revoked_at FROM identity.auth_session WHERE account_id=? AND audience='COURIER' ORDER BY id LIMIT 129")){
                q.setObject(1,driver);try(var r=q.executeQuery()){while(r.next())sessions.add(new Session(r.getObject(1,UUID.class),r.getLong(2),r.getTimestamp(3).toInstant(),r.getTimestamp(4).toInstant(),r.getTimestamp(5).toInstant(),instant(r,6)));}
            }assertTrue(sessions.size()<=128,"EXACT_DRIVER_SESSION_BUDGET");
            var refreshes=new ArrayList<Refresh>();try(var q=c.prepareStatement("SELECT r.id,r.session_id,r.expires_at,r.revoked_at FROM identity.refresh_token r JOIN identity.auth_session s ON s.id=r.session_id WHERE s.account_id=? AND s.audience='COURIER' ORDER BY r.id LIMIT 257")){
                q.setObject(1,driver);try(var r=q.executeQuery()){while(r.next())refreshes.add(new Refresh(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getTimestamp(3).toInstant(),instant(r,4)));}
            }assertTrue(refreshes.size()<=256,"EXACT_DRIVER_REFRESH_BUDGET");
            // Read this exact receipt under its existing private owner, never by
            // adding Runtime SELECT or a new membership. Other snapshot rows
            // were already read under their owning fixture role above.
            try(var st=c.createStatement()){
                try(var r=st.executeQuery("SELECT pg_get_userbyid(relowner) FROM pg_class WHERE oid='dispatch.workforce_assignment_receipt'::regclass")){assertTrue(r.next());assertEquals("dispatch_network_writer",r.getString(1));}
                st.execute("SET LOCAL ROLE dispatch_network_writer");
            }
            UUID key=null;try(var q=c.prepareStatement("SELECT operation_key FROM dispatch.workforce_assignment_receipt WHERE assignment_id=? AND target_id=? AND operation='REVOKE_SITE' ORDER BY result_version DESC LIMIT 1")){
                q.setObject(1,assignment);q.setObject(2,driver);try(var r=q.executeQuery()){if(r.next())key=r.getObject(1,UUID.class);}
            }c.commit();return new Snapshot(observed,driver,version,security,state,purpose,principal,environment,credential,verified,grants,sessions,refreshes,key);
        }
    }
    private static Instant instant(ResultSet r,int column)throws SQLException{var t=r.getTimestamp(column);return t==null?null:t.toInstant();}
    @Override public String toString(){return "CourierNativeIdentityControl[redacted]";}
    @Override public void close(){if(Thread.currentThread()!=owner)throw new IllegalStateException("NATIVE_IDENTITY_OWNER_THREAD_REQUIRED");closed=true;reader=null;customer=null;revoker=null;}
}
