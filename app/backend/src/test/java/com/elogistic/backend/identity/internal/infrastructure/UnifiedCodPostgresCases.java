package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.Location;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.junit.jupiter.api.Assertions.*;

final class UnifiedCodPostgresCases {
    static void cancelDropOff(javax.sql.DataSource source, UUID customer, String database) {
        var login=S003CustomerBrowserRuntime.operationsCustomerControlCredentials();
        var admission=new BusinessContactPostgresCases(source,customer,login.password(),java.time.Clock.systemUTC())
                .customerAdmission();
        var actions=new com.elogistic.backend.workflow.internal.CustomerShipmentActionAdmission(source,admission,
                new com.elogistic.backend.merchant.internal.infrastructure.JdbcBusinessWorkspaces(source,true,"TEST"));
        var writer=new com.elogistic.backend.orders.internal.infrastructure.JdbcPreIntakeCancellations(
                source,"TEST",()->true,database);
        var jdbc=new JdbcTemplate(source);
        var shipments=jdbc.queryForList("""
                SELECT s.id FROM orders.pilot_shipment s JOIN pricing.pilot_quote q ON q.id=s.quote_id
                JOIN finance.cod_obligation o ON o.shipment_id=s.id
                WHERE s.owner_type='PERSONAL' AND s.owner_id=? AND q.pickup_selection IS NULL
                  AND o.policy_version='PERSONAL_COD_CASH_V1'
                """,UUID.class,customer);
        assertEquals(3,shipments.size());
        for (var id:shipments) {
            var parcels=jdbc.queryForList("SELECT id FROM orders.pilot_parcel WHERE shipment_id=?",UUID.class,id);
            assertEquals(2,parcels.size());
            var cmd=new com.elogistic.backend.orders.api.CustomerCancellations.Command(id,parcels,UUID.randomUUID());
            var request=new com.elogistic.backend.identity.api.customer.CustomerRequestContext.Request(
                    UUID.randomUUID(),"trusted-synthetic-customer-claim");
            var receipt=actions.execute(request,null,null,id,(proof,activity)->writer.cancel(proof,cmd));
            var replay=actions.execute(request,null,null,id,(proof,activity)->writer.cancel(proof,cmd));
            assertEquals(receipt,replay);
            assertEquals(1,jdbc.queryForObject("""
                    SELECT count(*) FROM finance.cod_cancellation v JOIN finance.cod_obligation o ON o.id=v.obligation_id
                    WHERE v.shipment_id=? AND v.revision_id=? AND o.amount_vnd=5000000
                      AND NOT EXISTS (SELECT FROM finance.cod_collection c WHERE c.obligation_id=o.id)
                      AND NOT EXISTS (SELECT FROM dispatch.pilot_custody h WHERE h.shipment_id=v.shipment_id)
                    """,Integer.class,id,receipt.id()));
        }
    }

    static void upgrade(PostgreSQLContainer container) throws Exception {
        var realm=UUID.randomUUID();
        try (var fixture=new AdminOnboardingPostgresFixture(container,realm)) {
            var db=fixture.database();
            var base=db.flyway("latest",realm);
            base.migrate();
            fixture.staffOperator();
            var road=ReturnRecipientSchemaPostgresCases.roadServices(db,base);
            var continuous=add(road,"continuous-operations-test","122").load();
            continuous.migrate();
            continuous.validate();
            install(db,continuous);
        }
    }

    private static org.flywaydb.core.api.configuration.FluentConfiguration add(Flyway previous,String path,String target) {
        var config=previous.getConfiguration();
        var locations=new ArrayList<>(Arrays.asList(config.getLocations()));
        locations.add(new Location("classpath:"+path));
        return Flyway.configure().configuration(config).locations(locations.toArray(Location[]::new)).target(target);
    }

    private static Flyway install(Database db,Flyway continuous) {
        var config=add(continuous,"unified-cod-test","123");
        var params=new HashMap<>(continuous.getConfiguration().getPlaceholders());
        var jdbc=new JdbcTemplate(new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword()));
        String snapshot="""
            SELECT jsonb_agg(jsonb_build_array(id,shipment_id,organization_id,amount_vnd,policy_version,created_at)
                     ORDER BY id)::text FROM finance.cod_obligation
            """;
        String history=jdbc.queryForObject(snapshot,String.class);
        params.put("unifiedCodTestDatabase","wrong");
        assertThrows(FlywayException.class,()->config.placeholders(params).load().migrate());
        assertTrue(jdbc.queryForObject("SELECT to_regclass('finance.cod_beneficiary') IS NULL",Boolean.class));
        params.put("unifiedCodTestDatabase",db.name());
        var unified=config.placeholders(params).load();
        assertEquals(1,unified.migrate().migrationsExecuted);
        unified.validate();
        assertEquals(0,unified.migrate().migrationsExecuted);
        assertEquals(history,jdbc.queryForObject(snapshot,String.class));
        assertTrue(jdbc.queryForObject("""
            SELECT has_table_privilege('finance.cod_beneficiary','SELECT')
             AND has_table_privilege('finance.cod_beneficiary','INSERT')
             AND NOT has_table_privilege('finance.cod_beneficiary','DELETE,UPDATE,TRUNCATE,TRIGGER')
             AND has_table_privilege('finance.cod_cancellation','SELECT')
             AND NOT has_table_privilege('finance.cod_cancellation','INSERT,UPDATE,DELETE')
             AND NOT has_function_privilege('orders.guard_shipment_action()','EXECUTE')
             AND NOT EXISTS (SELECT FROM pg_class c,aclexplode(c.relacl) a WHERE c.relnamespace='finance'::regnamespace
                 AND a.grantee=0 AND c.relname IN ('cod_beneficiary','cod_cancellation'))
            """,Boolean.class));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM finance.cod_cancellation",Integer.class));
        var denied=assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->jdbc.update("""
            INSERT INTO finance.cod_beneficiary(id,kind,account_id)
            VALUES(gen_random_uuid(),'PERSONAL',gen_random_uuid())
            """));
        assertTrue(denied.getMessage().contains("COD_BENEFICIARY_BINDING_REQUIRED"));
        String authority="""
            SELECT jsonb_build_array(oid,proowner,proacl,prosecdef,proconfig,merchant.team_role_ceiling('OWNER'),
                (SELECT count(*) FROM merchant.member_grant WHERE permission='cod.statement.read'))::text
            FROM pg_proc WHERE oid='merchant.configure_local_workspace(uuid,text,uuid,text,uuid,text,text[],text)'::regprocedure
            AND NOT prosecdef AND NOT has_function_privilege(oid,'EXECUTE')
            """;
        var before=jdbc.queryForObject(authority,String.class);
        var forward=Flyway.configure().configuration(unified.getConfiguration()).target("124");
        params.put("unifiedCodTestDatabase","wrong");
        assertThrows(FlywayException.class,()->forward.placeholders(params).load().migrate());
        params.put("unifiedCodTestDatabase",db.name());
        var ownerStatements=forward.placeholders(params).load();
        assertEquals(1,ownerStatements.migrate().migrationsExecuted);
        ownerStatements.validate();
        assertEquals(0,ownerStatements.migrate().migrationsExecuted);
        assertEquals(before,jdbc.queryForObject(authority,String.class));
        return ownerStatements;
    }

    // roadServiceBookingIsolated already provisioned verified TEST owners at V122.
    static Flyway migrate(Database db,Flyway continuous) throws SQLException {
        var installed=install(db,continuous);
        try(var c=db.migrationConnection();var s=c.createStatement()) {
            s.execute("SET ROLE "+db.owner());
            UUID org,actor,member;
            long version,authority;
            try(var r=s.executeQuery("""
                SELECT o.id,m.account_id,m.id,m.version,m.authority_version
                FROM merchant.organization o JOIN merchant.membership m ON m.id=o.initial_owner_membership_id
                WHERE o.environment='TEST' AND o.state='ACTIVE' AND m.state='ACTIVE' AND m.role='OWNER'
                ORDER BY o.id LIMIT 1
                """)) {
                assertTrue(r.next());
                org=r.getObject(1,UUID.class);
                actor=r.getObject(2,UUID.class);
                member=r.getObject(3,UUID.class);
                version=r.getLong(4);
                authority=r.getLong(5);
            }
            String command="SELECT merchant.configure_local_workspace('%s','%s','"+org+"',NULL,'%s','%s',"+
                    "ARRAY[%s],'TEST owner statement scope')";
            String permission="'cod.statement.read'", grant="'dashboard.read',"+permission;
            UUID issue=UUID.randomUUID(),revoke=UUID.randomUUID();
            var add=command.formatted(issue,"GRANT",actor,"OWNER",grant);
            var remove=command.formatted(revoke,"REVOKE",actor,"OWNER",permission);
            s.execute("SET argopost.operator_environment='LOCAL'");
            assertEquals("23514",assertThrows(SQLException.class,()->s.execute(add)).getSQLState());
            s.execute("SET argopost.operator_environment='TEST'");
            for(var invalid:java.util.List.of(
                    add.replace(org.toString(),UUID.randomUUID().toString()),
                    command.formatted(issue,"GRANT",actor,"MANAGER",grant),
                    command.formatted(issue,"GRANT",UUID.randomUUID(),"OWNER",grant),
                    command.formatted(issue,"GRANT",actor,"OWNER",permission),
                    command.formatted(issue,"GRANT",actor,"OWNER",grant+",'shipment.export'"),
                    command.formatted(issue,"SUSPEND",actor,"OWNER",permission),
                    command.formatted(revoke,"REVOKE",actor,"OPERATOR",permission),
                    command.formatted(revoke,"REVOKE",actor,"OWNER",grant))) {
                assertEquals("23514",assertThrows(SQLException.class,()->s.execute(invalid)).getSQLState());
            }
            int changes=0;
            for(String sql:java.util.List.of(add,remove)) {
                for(int attempt=0;attempt<2;attempt++) {
                    try(var r=s.executeQuery(sql)) {
                        assertTrue(r.next());
                        assertEquals(member,r.getObject(1,UUID.class));
                    }
                }
                changes++;
                try(var r=s.executeQuery("""
                    SELECT m.version,m.authority_version,
                      (SELECT count(*) FROM merchant.member_grant WHERE membership_id=m.id
                         AND permission='cod.statement.read' AND scope='ORGANIZATION' AND facility_id IS NULL),
                      (SELECT count(*) FROM merchant.member_grant WHERE membership_id=m.id AND permission='dashboard.read'),
                      (SELECT count(*) FROM merchant.workspace_audit a JOIN merchant.workspace_command_receipt t
                         USING(request_id,operation,membership_id,organization_id)
                         WHERE a.membership_id=m.id AND request_id IN ('%s','%s'))
                    FROM merchant.membership m WHERE m.id='%s' AND m.state='ACTIVE'
                    """.formatted(issue,revoke,member))) {
                    assertTrue(r.next());
                    assertEquals(version+changes,r.getLong(1));
                    assertEquals(authority+changes,r.getLong(2));
                    assertEquals(sql.equals(add)?1:0,r.getInt(3));
                    assertEquals(1,r.getInt(4));
                    assertEquals(changes,r.getInt(5));
                }
            }
        }
        return installed;
    }
}
