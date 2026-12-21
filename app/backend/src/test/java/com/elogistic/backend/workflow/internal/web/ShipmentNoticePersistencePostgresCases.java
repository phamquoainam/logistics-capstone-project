package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.testsupport.ReviewedMigrationBaseline;
import com.elogistic.backend.testsupport.*;
import com.elogistic.backend.notifications.api.ShipmentNotices;
import com.elogistic.backend.notifications.api.ShipmentNotices.*;
import com.elogistic.backend.notifications.internal.infrastructure.JdbcShipmentNotices;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;

/** Owned storage/ACL fixtures only: random source IDs are NOT authoritative events.
 * No worker, recipient authorization, genuine notification or E2E claim. */
public final class ShipmentNoticePersistencePostgresCases {
    private final PostgreSQLContainer pg;
    public ShipmentNoticePersistencePostgresCases(PostgreSQLContainer pg){this.pg=pg;}
    private static String snapshot(AdminDashboardPostgresCases f){
        return f.jdbc.queryForObject("""
            SELECT jsonb_build_object('tables',(SELECT jsonb_object_agg(c.oid::text,jsonb_build_array(c.relowner,c.relacl))
              FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname IN
              ('identity','merchant','orders','pricing','warehouse','dispatch','finance','routing','notification') AND c.relkind IN ('r','p')),
              'functions',(SELECT jsonb_object_agg(p.oid::text,jsonb_build_array(p.proowner,p.proacl,p.prosecdef,p.proconfig))
              FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname IN
              ('identity','merchant','orders','pricing','warehouse','dispatch','finance','routing','notification')))::text
            """,String.class);
    }
    private static String facts(AdminDashboardPostgresCases f){
        StringBuilder result=new StringBuilder();
        for(String table:List.of("orders.pilot_shipment","orders.pilot_parcel","orders.pilot_tracking_event","pricing.pilot_quote","finance.pilot_shipping_obligation")) {
            String row="to_jsonb(t)";
            if(table.equals("pricing.pilot_quote")) {
                assertTrue(f.jdbc.queryForObject("SELECT NOT EXISTS(SELECT FROM pricing.pilot_quote t WHERE "
                    +"coalesce(to_jsonb(t)->'pickup_selection','null'::jsonb)<>'null'::jsonb OR "
                    +"coalesce(to_jsonb(t)->'cod_selection','null'::jsonb)<>'null'::jsonb)",Boolean.class));
                row="(to_jsonb(t)-'pickup_selection'-'cod_selection')";
            }
            result.append(f.jdbc.queryForObject("SELECT coalesce(jsonb_agg("+row+" ORDER BY "+row+"::text)::text,'[]') FROM "+table+" t",String.class));
        }
        return result.toString();
    }
    private static void sqlState(String state,org.junit.jupiter.api.function.Executable work){
        var failure=assertThrows(SQLException.class,work);assertEquals(state,failure.getSQLState());
    }
    private static void execute(PostgresTestcontainersSupport.Database db,String sql)throws Exception{
        try(var c=db.runtimeConnection();var q=c.createStatement()){q.execute(sql);}
    }
    private static int insert(PostgresTestcontainersSupport.Database db,UUID id,UUID event,UUID shipment,UUID recipient,String suffix)throws Exception{
        try(var c=db.runtimeConnection();var q=c.prepareStatement("""
            INSERT INTO notification.shipment_notice
             (id,source_event_id,source_kind,shipment_id,owner_kind,personal_owner_id,recipient_account_id,notice_type,channel,state,attempts,next_attempt_at,created_at)
             VALUES(?,?,'TRANSFER',?,'PERSONAL',?,?,'HANDOVER','IN_APP','QUEUED',0,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
            """+suffix)){
            q.setObject(1,id);q.setObject(2,event);q.setObject(3,shipment);q.setObject(4,recipient);q.setObject(5,recipient);return q.executeUpdate();
        }
    }
    public void freshUpgradeExactAclImmutableDedupStateRollbackAndConcurrency()throws Exception{
        var fresh=PostgresTestcontainersSupport.database(pg);
        try{
            fresh.flyway("latest").migrate();assertTrue(fresh.flyway("latest").validateWithResult().validationSuccessful);
            try(var c=fresh.runtimeConnection();var q=c.createStatement();var r=q.executeQuery("SELECT to_regclass('notification.shipment_notice') IS NOT NULL")){assertTrue(r.next());assertTrue(r.getBoolean(1));}
        }finally{OwnedTestDatabase.release(fresh);}
        var handle=PostgresTestcontainersSupport.database(pg);
        try(var f=new AdminDashboardPostgresCases(handle,UUID.randomUUID())){
            f.db.flyway("62",f.REALM).migrate();
            // Reuse existing genuine domain Booking fixture, not new business row DML.
            // Its provisioned admission is a component fixture, not runtime acceptance.
            f.businessAndPersonalBookingsShareFactsWithoutMerchantMembershipSubstitution();
            String old=snapshot(f),before=facts(f);
            String roles=f.jdbc.queryForObject("SELECT coalesce(jsonb_agg(to_jsonb(r) ORDER BY r.oid)::text,'[]') FROM pg_roles r",String.class);
            String memberships=f.jdbc.queryForObject("SELECT coalesce(jsonb_agg(to_jsonb(r) ORDER BY r.roleid,r.member)::text,'[]') FROM pg_auth_members r",String.class);
            assertEquals(ReviewedMigrationBaseline.pendingAfter("62"),f.db.flyway("latest",f.REALM).migrate().migrationsExecuted);
            assertEquals(before,facts(f));
            // Preserve every old owner/function and table ACL, except V90's
            // explicitly approved custody-column narrowing and Tracking's
            // pg_catalog search_path lock. No owner/ACL/INVOKER drift is allowed.
            String current=snapshot(f),custody=f.jdbc.queryForObject(
                    "SELECT 'dispatch.pilot_custody'::regclass::oid::text",String.class);
            String tracking=f.jdbc.queryForObject(
                    "SELECT 'orders.require_complete_pilot_tracking()'::regprocedure::oid::text",String.class);
            assertTrue(f.jdbc.queryForObject("""
                    SELECT ((?::jsonb->'tables')-?::text) <@ ((?::jsonb->'tables')-?::text)
                      AND (jsonb_set(?::jsonb,ARRAY['functions',?::text,'3'],
                        '["search_path=pg_catalog"]'::jsonb)->'functions') <@ (?::jsonb->'functions')
                      AND (?::jsonb->'functions'->?::text->3)='null'::jsonb
                      AND (?::jsonb->'functions'->?::text->3)='["search_path=pg_catalog"]'::jsonb
                      AND (?::jsonb->'tables'->?::text->0)=(?::jsonb->'tables'->?::text->0)
                    """,Boolean.class,old,custody,current,custody,old,tracking,current,
                    old,tracking,current,tracking,old,custody,current,custody),()->
                    f.jdbc.queryForObject("""
                        SELECT jsonb_build_object(
                          'tables',(SELECT jsonb_agg(coalesce(c.oid::regclass::text,e.key))
                            FROM jsonb_each(?::jsonb->'tables') e LEFT JOIN pg_class c ON c.oid=e.key::oid
                            WHERE (?::jsonb->'tables'->e.key) IS DISTINCT FROM e.value),
                          'functions',(SELECT jsonb_agg(coalesce(p.oid::regprocedure::text,e.key))
                            FROM jsonb_each(?::jsonb->'functions') e LEFT JOIN pg_proc p ON p.oid=e.key::oid
                            WHERE (?::jsonb->'functions'->e.key) IS DISTINCT FROM e.value))::text
                        """,String.class,old,current,old,current));
            assertTrue(f.jdbc.queryForObject("""
                SELECT NOT has_table_privilege(current_user,'dispatch.pilot_custody','SELECT')
                  AND NOT has_table_privilege(current_user,'dispatch.pilot_custody','INSERT')
                  AND (SELECT bool_and(has_column_privilege(current_user,'dispatch.pilot_custody',c,'SELECT'))
                    FROM unnest(ARRAY['acceptance_id','parcel_id','scan_id','shipment_id','station_code','actor_id',
                      'occurred_at','current_holder_kind','current_site_code','current_courier_id','custody_version',
                      'current_movement_id']) c)
                  AND (SELECT bool_and(has_column_privilege(current_user,'dispatch.pilot_custody',c,'INSERT')=
                    (c=ANY(ARRAY['acceptance_id','parcel_id','scan_id','shipment_id','station_code','actor_id','occurred_at'])))
                    FROM unnest(ARRAY['acceptance_id','parcel_id','scan_id','shipment_id','station_code','actor_id',
                      'occurred_at','current_holder_kind','current_site_code','current_courier_id','custody_version',
                      'current_movement_id']) c)
                  AND (SELECT bool_and(NOT has_column_privilege(current_user,'dispatch.pilot_custody',c,'SELECT')
                    AND NOT has_column_privilege(current_user,'dispatch.pilot_custody',c,'INSERT'))
                    FROM unnest(ARRAY['pickup_proof_id','pickup_scan_id']) c)
                """,Boolean.class));
            assertEquals(roles,f.jdbc.queryForObject("SELECT coalesce(jsonb_agg(to_jsonb(r) ORDER BY r.oid)::text,'[]') FROM pg_roles r",String.class));
            assertEquals(memberships,f.jdbc.queryForObject("SELECT coalesce(jsonb_agg(to_jsonb(r) ORDER BY r.roleid,r.member)::text,'[]') FROM pg_auth_members r",String.class));
            for(String permission:List.of("SELECT","INSERT"))assertTrue(f.jdbc.queryForObject("SELECT has_table_privilege(current_user,'notification.shipment_notice',?)",Boolean.class,permission));
            for(String permission:List.of("UPDATE","DELETE","TRUNCATE","REFERENCES","TRIGGER"))assertFalse(f.jdbc.queryForObject("SELECT has_table_privilege(current_user,'notification.shipment_notice',?)",Boolean.class,permission));
            var mutable=Set.of("state","attempts","next_attempt_at","failure_class","published_at","read_at");
            for(var column:f.jdbc.queryForList("SELECT attname FROM pg_attribute WHERE attrelid='notification.shipment_notice'::regclass AND attnum>0 AND NOT attisdropped",String.class))
                assertEquals(mutable.contains(column),f.jdbc.queryForObject("SELECT has_column_privilege(current_user,'notification.shipment_notice',?,'UPDATE')",Boolean.class,column),column);
            assertFalse(f.jdbc.queryForObject("SELECT has_function_privilege(current_user,'notification.guard_shipment_notice()','EXECUTE')",Boolean.class));
            assertFalse(f.jdbc.queryForObject("SELECT pg_has_role(current_user,?,'USAGE')",Boolean.class,f.db.owner()));
            assertEquals(0,f.jdbc.queryForObject("SELECT count(*) FROM pg_class c CROSS JOIN LATERAL aclexplode(c.relacl) a WHERE c.oid='notification.shipment_notice'::regclass AND (a.grantee=0 OR a.is_grantable)",Integer.class));
            var personal=f.jdbc.queryForMap("SELECT id,owner_id FROM orders.pilot_shipment WHERE owner_type='PERSONAL'");
            UUID shipment=(UUID)personal.get("id"),owner=(UUID)personal.get("owner_id"),event=UUID.randomUUID(),id=UUID.randomUUID();
            assertEquals(1,insert(f.db,id,event,shipment,owner,""));
            sqlState("23505",()->insert(f.db,UUID.randomUUID(),event,shipment,owner,""));
            sqlState("23502",()->insert(f.db,UUID.randomUUID(),null,shipment,owner,""));
            UUID wrong=f.customer();sqlState("23503",()->insert(f.db,UUID.randomUUID(),UUID.randomUUID(),shipment,wrong,""));
            for(String column:List.of("source_event_id","recipient_account_id","shipment_id"))sqlState("42501",()->execute(f.db,"UPDATE notification.shipment_notice SET "+column+"=gen_random_uuid() WHERE id='"+id+"'"));
            for(String command:List.of("DELETE FROM notification.shipment_notice","TRUNCATE notification.shipment_notice","SET ROLE "+f.db.owner()))sqlState("42501",()->execute(f.db,command));
            sqlState("23514",()->f.db.ownerExecute("UPDATE notification.shipment_notice SET source_event_id=gen_random_uuid() WHERE id='"+id+"'"));
            sqlState("23514",()->execute(f.db,"UPDATE notification.shipment_notice SET state='FAILED',attempts=1,next_attempt_at=NULL,failure_class=NULL WHERE id='"+id+"'"));
            execute(f.db,"UPDATE notification.shipment_notice SET state='PUBLISHED',attempts=1,next_attempt_at=NULL,published_at=clock_timestamp() WHERE id='"+id+"'");
            execute(f.db,"UPDATE notification.shipment_notice SET read_at=clock_timestamp() WHERE id='"+id+"' AND read_at IS NULL");
            Instant read=f.jdbc.queryForObject("SELECT read_at FROM notification.shipment_notice WHERE id=?",Timestamp.class,id).toInstant();
            execute(f.db,"UPDATE notification.shipment_notice SET read_at=clock_timestamp() WHERE id='"+id+"' AND read_at IS NULL");
            assertEquals(read,f.jdbc.queryForObject("SELECT read_at FROM notification.shipment_notice WHERE id=?",Timestamp.class,id).toInstant());
            for(String change:List.of("read_at=NULL","attempts=2","state='QUEUED',next_attempt_at=clock_timestamp()"))sqlState("23514",()->execute(f.db,"UPDATE notification.shipment_notice SET "+change+" WHERE id='"+id+"'"));
            UUID concurrent=UUID.randomUUID();
            try(var pool=Executors.newFixedThreadPool(2)){
                var one=pool.submit(()->insert(f.db,UUID.randomUUID(),concurrent,shipment,owner," ON CONFLICT(source_event_id,recipient_account_id,notice_type,channel) DO NOTHING"));
                var two=pool.submit(()->insert(f.db,UUID.randomUUID(),concurrent,shipment,owner," ON CONFLICT(source_event_id,recipient_account_id,notice_type,channel) DO NOTHING"));
                assertEquals(1,one.get(15,TimeUnit.SECONDS)+two.get(15,TimeUnit.SECONDS));
            }
            for(int attempt=1;attempt<=5;attempt++){
                String change=attempt==5?"state='FAILED',next_attempt_at=NULL,failure_class='RETRY_EXHAUSTED'":"next_attempt_at=next_attempt_at+interval '1 second',failure_class='SOURCE_UNAVAILABLE'";
                assertEquals(1,f.jdbc.update("UPDATE notification.shipment_notice SET attempts=?,"+change+" WHERE source_event_id=? AND attempts=?",attempt,concurrent,attempt-1));
                assertEquals(0,f.jdbc.update("UPDATE notification.shipment_notice SET attempts=? WHERE source_event_id=? AND attempts=?",attempt,concurrent,attempt-1));
            }
            sqlState("23514",()->execute(f.db,"UPDATE notification.shipment_notice SET state='PUBLISHED',published_at=clock_timestamp(),failure_class=NULL WHERE source_event_id='"+concurrent+"'"));
            var business=f.jdbc.queryForMap("SELECT id,organization_id,facility_id,creator_account_id FROM orders.pilot_shipment WHERE owner_type='BUSINESS'");
            f.jdbc.update("""
                INSERT INTO notification.shipment_notice(id,source_event_id,source_kind,shipment_id,owner_kind,organization_id,facility_id,recipient_account_id,notice_type,channel,state,attempts,next_attempt_at,created_at)
                 VALUES(?,?,'DELIVERY',?,'BUSINESS',?,?,?,'DELIVERY_COMPLETED','IN_APP','QUEUED',0,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                """,UUID.randomUUID(),UUID.randomUUID(),business.get("id"),business.get("organization_id"),business.get("facility_id"),business.get("creator_account_id"));
            UUID rollback=UUID.randomUUID();
            sqlState("23514",()->execute(f.db,"INSERT INTO notification.shipment_notice SELECT gen_random_uuid(),gen_random_uuid(),source_kind,shipment_id,owner_kind,personal_owner_id,organization_id,facility_id,recipient_account_id,notice_type,channel,'QUEUED',0,CURRENT_TIMESTAMP-interval '1 microsecond',NULL,CURRENT_TIMESTAMP,NULL,NULL FROM notification.shipment_notice WHERE id='"+id+"'"));
            // One transaction timestamp keeps the valid rollback fixture within
            // next_attempt_at >= created_at; independent volatile reads do not.
            try(var c=f.db.runtimeConnection();var q=c.prepareStatement("INSERT INTO notification.shipment_notice SELECT ?,gen_random_uuid(),source_kind,shipment_id,owner_kind,personal_owner_id,organization_id,facility_id,recipient_account_id,notice_type,channel,'QUEUED',0,CURRENT_TIMESTAMP,NULL,CURRENT_TIMESTAMP,NULL,NULL FROM notification.shipment_notice WHERE id=?")){
                c.setAutoCommit(false);q.setObject(1,rollback);q.setObject(2,id);assertEquals(1,q.executeUpdate());c.rollback();
            }
            assertEquals(0,f.jdbc.queryForObject("SELECT count(*) FROM notification.shipment_notice WHERE id=?",Integer.class,rollback));
            scopedCommands(f,shipment,owner,wrong);
            noticeOwnerBindings(f,shipment,owner,business);
            initialOwnerReadScope(f,(UUID)business.get("organization_id"),(UUID)business.get("creator_account_id"));
            retainedConsumerSqlBindings(f,shipment,owner,business);
            assertEquals(before,facts(f));
            assertEquals(0,f.db.flyway("latest",f.REALM).migrate().migrationsExecuted);
            assertTrue(f.db.flyway("latest",f.REALM).validateWithResult().validationSuccessful);
        }finally{OwnedTestDatabase.release(handle);}
    }

    private static void noticeOwnerBindings(AdminDashboardPostgresCases f,UUID personal,UUID owner,Map<String,Object> business){
        var bindings=new com.elogistic.backend.orders.internal.infrastructure.JdbcShipmentNoticeBindings(f.source,true);
        var tx=new TransactionTemplate(new DataSourceTransactionManager(f.source));tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
        for(UUID shipment:List.of(personal,(UUID)business.get("id"))){
            var parcels=Set.copyOf(f.jdbc.query("SELECT id FROM orders.pilot_parcel WHERE shipment_id=?",(r,n)->r.getObject(1,UUID.class),shipment));
            com.elogistic.backend.orders.api.ShipmentNoticeBindings.Access proof=(resource,id,exact)->{assertSame(TransactionSynchronizationManager.getResource(f.source),resource);assertEquals(shipment,id);assertEquals(parcels,exact);};
            tx.executeWithoutResult(status->{
                var result=bindings.read(proof,shipment,parcels);assertEquals(shipment,result.shipmentId());
                if(shipment.equals(personal)){assertEquals("PERSONAL",result.ownerKind().name());assertEquals(owner,result.personalOwnerId());assertNull(result.organizationId());}
                else{assertEquals("BUSINESS",result.ownerKind().name());assertNull(result.personalOwnerId());assertEquals(business.get("organization_id"),result.organizationId());assertEquals(business.get("facility_id"),result.facilityId());}
            });
        }
    }
    private static void initialOwnerReadScope(AdminDashboardPostgresCases f,UUID org,UUID owner)throws Exception{
        // Genuine owning Merchant query/operator in an isolated component fixture;
        // callback admission is still not live Identity/runtime acceptance.
        UUID manager=f.customer();
        f.db.ownerExecute("SET argopost.operator_environment='TEST';SELECT merchant.configure_local_workspace('"+UUID.randomUUID()+"','GRANT','"+org+"','Synthetic organization','"+manager+"','MANAGER',ARRAY['dashboard.read','shipment.draft.read'],'Synthetic initial Owner read-scope test')");
        var workspaces=new com.elogistic.backend.merchant.internal.infrastructure.JdbcBusinessWorkspaces(f.source,true,"TEST");
        var tx=new TransactionTemplate(new DataSourceTransactionManager(f.source));
        var recipients=new com.elogistic.backend.merchant.internal.infrastructure.JdbcShipmentNoticeRecipients(f.source,workspaces,true,"TEST");
        var recipientAccess=new com.elogistic.backend.merchant.api.customer.ShipmentNoticeRecipients.Access(){
            public void requireCurrent(Object resource,UUID organization){assertEquals(org,organization);assertSame(TransactionSynchronizationManager.getResource(f.source),resource);assertTrue(TransactionSynchronizationManager.isActualTransactionActive());}
            public boolean eligibleAccount(UUID account){return account.equals(owner)||account.equals(manager);}
        };
        assertThrows(com.elogistic.backend.merchant.api.customer.ShipmentNoticeRecipients.Unavailable.class,()->recipients.initialOwnerReference(recipientAccess,org));
        tx.executeWithoutResult(status->{
            assertEquals(Optional.of(owner),recipients.initialOwnerReference(recipientAccess,org));
            assertTrue(recipients.current(recipientAccess,org,owner,null));
            assertFalse(recipients.current(recipientAccess,org,manager,null),"Role/grant read access cannot replace genuine initial Owner binding");
            assertFalse(recipients.current(recipientAccess,org,owner,UUID.randomUUID()));
        });
        var revoked=new com.elogistic.backend.merchant.api.customer.ShipmentNoticeRecipients.Access(){
            public void requireCurrent(Object resource,UUID organization){recipientAccess.requireCurrent(resource,organization);}
            public boolean eligibleAccount(UUID account){return false;}
        };
        tx.executeWithoutResult(status->assertFalse(recipients.current(revoked,org,owner,null)));
        var escaped=new java.util.concurrent.atomic.AtomicReference<com.elogistic.backend.merchant.api.customer.BusinessWorkspaces.Scope>();
        for(UUID account:List.of(owner,manager)){
            var access=new com.elogistic.backend.merchant.api.customer.BusinessWorkspaces.Access(){
                public UUID accountId(){requireCurrent();return account;}
                public void requireCurrent(){assertTrue(TransactionSynchronizationManager.isActualTransactionActive());}
                public boolean eligibleAccount(UUID subject){return subject.equals(owner)||subject.equals(manager);}
            };
            tx.executeWithoutResult(status->workspaces.inOrganization(access,org,scope->{
                if(account.equals(owner)){scope.requireInitialOwner();escaped.set(scope);}
                else assertEquals("BUSINESS_CONTEXT_UNAVAILABLE",assertThrows(com.elogistic.backend.merchant.api.customer.BusinessWorkspaces.Failure.class,scope::requireInitialOwner).getMessage());
                return null;
            }));
        }
        tx.executeWithoutResult(status->assertThrows(com.elogistic.backend.merchant.api.customer.BusinessWorkspaces.Failure.class,escaped.get()::requireInitialOwner));
    }

    /** Real owning SQL/Identity locks/storage, explicit source metadata fixture.
     * This does NOT prove genuine Dispatch/Mobile events or runtime acceptance. */
    private static void retainedConsumerSqlBindings(AdminDashboardPostgresCases f,UUID personal,UUID owner,Map<String,Object> business){
        var events=new HashMap<UUID,com.elogistic.backend.dispatch.api.LinehaulOccurrences.Occurrence>();
        for(UUID shipment:List.of(personal,(UUID)business.get("id"))){
            var parcels=f.jdbc.query("SELECT id FROM orders.pilot_parcel WHERE shipment_id=? ORDER BY id",(r,n)->r.getObject(1,UUID.class),shipment);
            UUID event=UUID.randomUUID();events.put(event,new com.elogistic.backend.dispatch.api.LinehaulOccurrences.Occurrence(event,events.size()+1,shipment,parcels,com.elogistic.backend.dispatch.api.LinehaulOccurrences.Type.HANDOVER_CONFIRMED,Instant.now(),"FIXTURE-ORIGIN",UUID.randomUUID(),UUID.randomUUID()));
        }
        var retained=new com.elogistic.backend.dispatch.api.LinehaulOccurrences(){
            public Optional<Occurrence> find(UUID id){return Optional.ofNullable(events.get(id));}
            public Page read(long after,int limit){throw new AssertionError("NO_GLOBAL_LOOKUP_FOR_EVENT_PROCESSING");}
            public Page forShipment(UUID shipment,long after,int limit){throw new AssertionError("EVENT_FIXTURE_ONLY");}
        };
        var bindings=new com.elogistic.backend.orders.internal.infrastructure.JdbcShipmentNoticeBindings(f.source,true);
        var recipients=new com.elogistic.backend.merchant.internal.infrastructure.JdbcShipmentNoticeRecipients(f.source,new com.elogistic.backend.merchant.internal.infrastructure.JdbcBusinessWorkspaces(f.source,true,"TEST"),true,"TEST");
        var identity=new com.elogistic.backend.identity.internal.infrastructure.JdbcCustomerRecipientEligibility(f.source);
        var storage=new JdbcShipmentNotices(f.source,Clock.systemUTC());
        var composition=new com.elogistic.backend.workflow.internal.RetainedShipmentNotices(f.source,retained,bindings,recipients,identity,storage);
        var tx=new TransactionTemplate(new DataSourceTransactionManager(f.source));tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
        for(var event:List.copyOf(events.values())){
            assertEquals(Outcome.PUBLISHED,tx.execute(s->composition.process(event.id())));
            tx.executeWithoutResult(s->{
                assertEquals(Outcome.NO_WORK,composition.process(event.id()));
                // Inspect this transaction before commit releases its locks. NO_WORK alone
                // also passes after a redundant INSERT and SELECT FOR UPDATE.
                assertEquals(List.of("AccessShareLock"),f.jdbc.queryForList("""
                    SELECT DISTINCT mode FROM pg_catalog.pg_locks
                    WHERE pid=pg_catalog.pg_backend_pid() AND granted AND locktype='relation'
                      AND relation='notification.shipment_notice'::regclass
                    """,String.class));
            });
            assertEquals(1,f.jdbc.queryForObject("SELECT count(*) FROM notification.shipment_notice WHERE source_event_id=? AND state='PUBLISHED' AND attempts=1",Integer.class,event.id()));
            var notice=new Source(event.id(),SourceKind.TRANSFER,event.shipmentId(),event.shipmentId().equals(personal)?OwnerKind.PERSONAL:OwnerKind.BUSINESS,event.shipmentId().equals(personal)?owner:null,event.shipmentId().equals(personal)?null:(UUID)business.get("organization_id"),event.shipmentId().equals(personal)?null:(UUID)business.get("facility_id"),event.shipmentId().equals(personal)?owner:(UUID)business.get("creator_account_id"),Type.HANDOVER);
            tx.executeWithoutResult(s->composition.requireSourceCurrent(notice));
        }
        var original=events.values().iterator().next();UUID rollbackEvent=UUID.randomUUID();
        var rollback=new com.elogistic.backend.dispatch.api.LinehaulOccurrences.Occurrence(rollbackEvent,3,original.shipmentId(),original.parcelIds(),original.type(),original.occurredAt(),original.siteCode(),original.tripId(),UUID.randomUUID());events.put(rollbackEvent,rollback);
        ShipmentNotices failAfterEnqueue=new ShipmentNotices(){
            public UUID enqueue(SourceAdmission access,Source event){UUID result=storage.enqueue(access,event);events.remove(event.eventId());return result;}
            public Outcome publish(SourceAdmission access,Source event){return storage.publish(access,event);}
            public Page list(InboxAccess access,int page){throw new AssertionError();}public long unread(InboxAccess access){throw new AssertionError();}public Notice markRead(InboxAccess access,UUID notice){throw new AssertionError();}
        };
        var failing=new com.elogistic.backend.workflow.internal.RetainedShipmentNotices(f.source,retained,bindings,recipients,identity,failAfterEnqueue);
        assertThrows(ShipmentNotices.Failure.class,()->tx.execute(s->failing.process(rollbackEvent)));
        assertEquals(0,f.jdbc.queryForObject("SELECT count(*) FROM notification.shipment_notice WHERE source_event_id=?",Integer.class,rollbackEvent));
        events.put(rollbackEvent,rollback);assertEquals(Outcome.PUBLISHED,tx.execute(s->composition.process(rollbackEvent)));
        assertEquals(1,f.jdbc.queryForObject("SELECT count(*) FROM notification.shipment_notice WHERE source_event_id=?",Integer.class,rollbackEvent));
    }

    private static void scopedCommands(AdminDashboardPostgresCases f,UUID shipment,UUID owner,UUID foreign) throws SQLException{
        // Explicit component admission fixtures. There is no production binding,
        // issuer, worker or real Transfer/Delivery producer behind these objects.
        var tx=new TransactionTemplate(new DataSourceTransactionManager(f.source));
        class Gate implements SourceAdmission {
            Verification source=Verification.CURRENT,recipient=Verification.CURRENT;int calls;boolean denyAfterWrite;
            public void requireCurrent(){if(denyAfterWrite&&++calls==2)throw new ShipmentNotices.Failure("NOTICE_NOT_AUTHORIZED");}
            public Verification source(Source value){return source;}
            public Verification recipient(Source value){return recipient;}
        }
        class Inbox implements InboxAccess {
            final UUID account;boolean revoked;Inbox(UUID account){this.account=account;}
            public void requireCurrent(){if(revoked)throw new ShipmentNotices.Failure("NOTICE_NOT_AUTHORIZED");}
            public UUID accountId(){return account;}public OwnerKind ownerKind(){return OwnerKind.PERSONAL;}
            public UUID organizationId(){return null;}public boolean organizationWide(){return false;}public Set<UUID> readableFacilities(){return Set.of();}
            boolean sourceUnavailable;
            public void requireShipment(Source event){
                requireCurrent();
                assertEquals(account,event.recipientId());
                assertEquals(shipment,event.shipmentId());
                if(sourceUnavailable)throw new ShipmentNotices.Failure("NOTICE_SOURCE_UNAVAILABLE");
            }
        }
        var store=new JdbcShipmentNotices(f.source,Clock.systemUTC());var gate=new Gate();var inbox=new Inbox(owner);
        var event=new Source(UUID.randomUUID(),SourceKind.TRANSFER,shipment,OwnerKind.PERSONAL,owner,null,null,owner,Type.RECEIVING);
        assertEquals("NOTICE_TRANSACTION_REQUIRED",assertThrows(ShipmentNotices.Failure.class,()->store.enqueue(gate,event)).getMessage());
        assertEquals("NOTICE_TRANSACTION_REQUIRED",assertThrows(ShipmentNotices.Failure.class,()->store.alreadyPublished(gate,event)).getMessage());
        assertEquals(Boolean.FALSE,tx.execute(s->store.alreadyPublished(gate,event)));
        UUID id=tx.execute(s->store.enqueue(gate,event));assertEquals(id,tx.execute(s->store.enqueue(gate,event)));
        assertEquals(Boolean.FALSE,tx.execute(s->store.alreadyPublished(gate,event)));
        long before=tx.execute(s->store.unread(inbox));
        assertEquals(Outcome.PUBLISHED,tx.execute(s->store.publish(gate,event)));assertEquals(Outcome.NO_WORK,tx.execute(s->store.publish(gate,event)));
        assertEquals(Boolean.TRUE,tx.execute(s->store.alreadyPublished(gate,event)));
        gate.recipient=Verification.INVALID;
        assertEquals(Boolean.FALSE,tx.execute(s->store.alreadyPublished(gate,event)));
        gate.recipient=Verification.CURRENT;gate.source=Verification.UNAVAILABLE;
        assertEquals(Boolean.FALSE,tx.execute(s->store.alreadyPublished(gate,event)));
        gate.source=Verification.CURRENT;
        var conflict=new Source(event.eventId(),event.kind(),UUID.randomUUID(),OwnerKind.PERSONAL,owner,null,null,owner,event.type());
        assertEquals("NOTICE_BINDING_CONFLICT",assertThrows(ShipmentNotices.Failure.class,()->tx.execute(s->store.alreadyPublished(gate,conflict))).getMessage());
        assertEquals(before+1,tx.execute(s->store.unread(inbox)).longValue());
        var read=tx.execute(s->store.markRead(inbox,id));assertNotNull(read.readAt());assertNotNull(read.publishedAt());
        assertEquals(read,tx.execute(s->store.markRead(inbox,id)));assertEquals(before,tx.execute(s->store.unread(inbox)).longValue());
        // A committed read timestamp is immutable. An independent transaction
        // holding this row must not block a replay or suppress source validation.
        try(var holder=f.db.runtimeConnection()){
            holder.setAutoCommit(false);
            try(var lock=holder.prepareStatement("SELECT id FROM notification.shipment_notice WHERE id=? FOR UPDATE")){
                lock.setObject(1,id);
                try(var result=lock.executeQuery()){assertTrue(result.next());}
                tx.executeWithoutResult(s->{
                    f.jdbc.execute("SET LOCAL lock_timeout='500ms'");
                    assertEquals(read,store.markRead(inbox,id));
                });
            }finally{holder.rollback();}
        }
        inbox.sourceUnavailable=true;
        assertEquals("NOTICE_SOURCE_UNAVAILABLE",assertThrows(ShipmentNotices.Failure.class,
            ()->tx.execute(s->store.markRead(inbox,id))).getMessage());
        inbox.sourceUnavailable=false;
        var other=new Inbox(foreign);assertEquals(0L,tx.execute(s->store.unread(other)).longValue());assertTrue(tx.execute(s->store.list(other,0)).items().isEmpty());
        assertEquals("NOTICE_NOT_FOUND",assertThrows(ShipmentNotices.Failure.class,()->tx.execute(s->store.markRead(other,id))).getMessage());
        inbox.revoked=true;assertThrows(ShipmentNotices.Failure.class,()->tx.execute(s->store.list(inbox,0)));assertThrows(ShipmentNotices.Failure.class,()->tx.execute(s->store.unread(inbox)));assertThrows(ShipmentNotices.Failure.class,()->tx.execute(s->store.markRead(inbox,id)));inbox.revoked=false;
        var revoked=new Source(UUID.randomUUID(),SourceKind.TRANSFER,shipment,OwnerKind.PERSONAL,owner,null,null,owner,Type.HANDOVER);
        tx.execute(s->store.enqueue(gate,revoked));gate.recipient=Verification.INVALID;
        assertEquals(Outcome.BLOCKED,tx.execute(s->store.publish(gate,revoked)));gate.recipient=Verification.CURRENT;
        gate.source=Verification.INVALID;
        assertEquals("NOTICE_NOT_AUTHORIZED",assertThrows(ShipmentNotices.Failure.class,()->tx.execute(s->store.enqueue(gate,new Source(UUID.randomUUID(),SourceKind.TRANSFER,shipment,OwnerKind.PERSONAL,owner,null,null,owner,Type.HANDOVER)))).getMessage());
        gate.source=Verification.CURRENT;
        var retry=new Source(UUID.randomUUID(),SourceKind.TRANSFER,shipment,OwnerKind.PERSONAL,owner,null,null,owner,Type.HANDOVER);tx.execute(s->store.enqueue(gate,retry));gate.source=Verification.UNAVAILABLE;
        for(int attempt=1;attempt<=5;attempt++){
            var later=new JdbcShipmentNotices(f.source,Clock.offset(Clock.systemUTC(),Duration.ofHours(attempt)));
            assertEquals(attempt==5?Outcome.FAILED:Outcome.RETRY_WAIT,tx.execute(s->later.publish(gate,retry)));
        }
        gate.source=Verification.CURRENT;gate.calls=0;gate.denyAfterWrite=true;
        long rows=f.jdbc.queryForObject("SELECT count(*) FROM notification.shipment_notice",Long.class);
        assertThrows(ShipmentNotices.Failure.class,()->tx.execute(s->store.enqueue(gate,new Source(UUID.randomUUID(),SourceKind.TRANSFER,shipment,OwnerKind.PERSONAL,owner,null,null,owner,Type.HANDOVER))));
        assertEquals(rows,f.jdbc.queryForObject("SELECT count(*) FROM notification.shipment_notice",Long.class));
    }
}
