package com.elogistic.backend.pricing.internal.infrastructure;

import com.elogistic.backend.pricing.api.HistoricalTariffServices;
import com.elogistic.backend.pricing.internal.HistoricalTariffServicesConfiguration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class HistoricalTariffServicesTests {
    private JdbcDataSource source;private JdbcTemplate jdbc;private TransactionTemplate tx;private JdbcHistoricalTariffServices reader;
    @BeforeEach void setup(){
        source=new JdbcDataSource();source.setURL("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");jdbc=new JdbcTemplate(source);jdbc.execute("CREATE SCHEMA pricing");
        jdbc.execute("CREATE TABLE pricing.pilot_tariff_version(version VARCHAR PRIMARY KEY,service_code VARCHAR,effective_from TIMESTAMP,effective_to TIMESTAMP,private_rate BIGINT)");
        jdbc.update("INSERT INTO pricing.pilot_tariff_version VALUES('HISTORICAL-2026','LEGACY_SERVICE','2025-01-01','2025-12-01',59000)");
        jdbc.update("INSERT INTO pricing.pilot_tariff_version VALUES('CURRENT-2026','CURRENT_SERVICE','2026-01-01',NULL,99000)");
        tx=new TransactionTemplate(new DataSourceTransactionManager(source));reader=new JdbcHistoricalTariffServices(source,true);
    }
    private void current(Object physical){assertInstanceOf(ConnectionHolder.class,physical);assertSame(TransactionSynchronizationManager.getResource(source),physical);}
    private <T>T inTx(Supplier<T> work){return tx.execute(status->work.get());}
    @Test void exactHistoricalServiceSurvivesExpiryAndNewPublicationWithoutRepricing(){
        var result=inTx(()->reader.get(this::current,"HISTORICAL-2026"));assertEquals("LEGACY_SERVICE",result.serviceCode());assertEquals("HISTORICAL-2026",result.tariffVersion());
        var json=JsonMapper.builder().build();assertEquals(java.util.Set.of("tariffVersion","serviceCode"),json.readTree(json.writeValueAsString(result)).propertyNames());
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM pricing.pilot_tariff_version",Integer.class));
    }
    @Test void unknownInvalidOrCorruptMetadataNeverUsesCurrentOrHardcodedService(){
        for(String version:new String[]{null,"","UNKNOWN-VERSION","x' OR 1=1","a".repeat(65)})assertThrows(IllegalStateException.class,()->inTx(()->reader.get(this::current,version)));
        jdbc.update("UPDATE pricing.pilot_tariff_version SET service_code=NULL WHERE version='HISTORICAL-2026'");assertThrows(IllegalStateException.class,()->inTx(()->reader.get(this::current,"HISTORICAL-2026")));
    }
    @Test void escapedDisabledAndRevokedReadersCannotReturnService(){
        assertThrows(IllegalStateException.class,()->reader.get(this::current,"HISTORICAL-2026"));
        assertThrows(IllegalStateException.class,()->inTx(()->new JdbcHistoricalTariffServices(source,false).get(this::current,"HISTORICAL-2026")));
        int[] checks={0};assertThrows(SecurityException.class,()->inTx(()->reader.get(resource->{current(resource);if(++checks[0]>1)throw new SecurityException("REVOKED");},"HISTORICAL-2026")));assertEquals(2,checks[0]);
    }
    @Test void ownerLocalBeanPreservesHistoricalServiceAndRequiresSortingOptIn(){
        for(String mode:List.of("LOCAL","TEST")){
            var env=sortingEnvironment().withProperty("shipping.pilot.environment",mode)
                .withProperty("identity.admin-dashboard.environment",mode)
                .withProperty("shipping.pilot.station-sorting-enabled","true");
            try(var context=new AnnotationConfigApplicationContext()){
                context.setEnvironment(env);context.registerBean(javax.sql.DataSource.class,()->source);
                context.register(HistoricalTariffServicesConfiguration.class);context.refresh();
                var bean=context.getBean(HistoricalTariffServices.class);
                var result=inTx(()->bean.get(this::current,"HISTORICAL-2026"));
                assertEquals(new HistoricalTariffServices.Service("HISTORICAL-2026","LEGACY_SERVICE"),result);
            }
        }
        var denied=new ArrayList<MockEnvironment>();
        denied.add(new MockEnvironment());denied.add(sortingEnvironment());
        for(var entry:Map.of("shipping.pilot.environment","PRODUCTION",
                "identity.admin-dashboard.environment","TEST","customer.rollout","PRODUCTION",
                "identity.operations.enabled","false","shipping.pilot.station-inventory-enabled","false").entrySet())
            denied.add(sortingEnvironment().withProperty("shipping.pilot.station-sorting-enabled","true")
                .withProperty(entry.getKey(),entry.getValue()));
        for(String profile:List.of("production","prod")){
            var env=sortingEnvironment().withProperty("shipping.pilot.station-sorting-enabled","true");
            env.setActiveProfiles("customer","identity",profile);denied.add(env);
        }
        for(var env:denied){
            var bean=new HistoricalTariffServicesConfiguration().historicalTariffServices(source,env);
            assertEquals("HISTORICAL_TARIFF_SERVICE_UNAVAILABLE",assertThrows(IllegalStateException.class,
                ()->inTx(()->bean.get(this::current,"HISTORICAL-2026"))).getMessage());
        }
        assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM pricing.pilot_tariff_version",Integer.class));
    }
    private MockEnvironment sortingEnvironment(){
        var env=new MockEnvironment().withProperty("shipping.pilot.environment","LOCAL")
            .withProperty("identity.admin-dashboard.environment","LOCAL").withProperty("customer.rollout","SANDBOX")
            .withProperty("identity.operations.enabled","true").withProperty("shipping.pilot.station-inventory-enabled","true");
        env.setActiveProfiles("customer","identity");return env;
    }
}
