package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodCaseAccess.*;
import com.elogistic.backend.finance.api.CodCorrections.Offer;
import com.elogistic.backend.finance.api.CodCorrections.Step;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable;
import com.elogistic.backend.finance.internal.infrastructure.UnifiedCorrectionDuties.Case;
import com.elogistic.backend.finance.internal.infrastructure.UnifiedCorrectionDuties.Duty;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

/** Isolated assignment tests. Real Station, session and monetary evidence are exercised separately. */
public class UnifiedCorrectionDutiesTests {
    @TempDir Path folder;
    final JdbcDataSource db=new JdbcDataSource();
    final JdbcTemplate sql=new JdbcTemplate(db);
    final MockEnvironment env=new MockEnvironment();
    final TransactionTemplate tx=new TransactionTemplate(new DataSourceTransactionManager(db));
    final UnifiedCorrectionDuties duties=new UnifiedCorrectionDuties(db,env);
    final Instant now=Instant.now();
    final Duty courier=new Duty(randomUUID(),1,randomUUID(),Action.COD_CORRECTION_COURIER,now.minusSeconds(60),now.plusSeconds(300),false);
    final Duty cashier=new Duty(randomUUID(),1,randomUUID(),Action.COD_CORRECTION_CASHIER,now.minusSeconds(60),now.plusSeconds(300),false);
    final Case item=new Case(randomUUID(),randomUUID(),randomUUID(),randomUUID(),randomUUID(),randomUUID(),1,30,null,
            courier,cashier,randomUUID());
    final Binding preview=new Binding(courier.permission(),Operation.PREVIEW,item.station(),item.caseId(),1,null);

    public static java.sql.Timestamp clock() { return java.sql.Timestamp.from(Instant.now()); }
    public static long xid() { return 2; }

    @BeforeEach void prepare() throws Exception {
        db.setURL("jdbc:h2:mem:"+randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        sql.execute("CREATE ALIAS clock_timestamp FOR \""+getClass().getName()+".clock\"");
        sql.execute("CREATE ALIAS pg_current_xact_id_if_assigned FOR \""+getClass().getName()+".xid\"");
        sql.execute("""
                CREATE SCHEMA finance;
                CREATE DOMAIN xid AS bigint;
                CREATE TABLE finance.cod_control_revision(id UUID,actor_id UUID,organization_id UUID,
                    obligation_id UUID,revision bigint,recorded_at timestamp with time zone,
                    valid_until timestamp with time zone,disputed boolean,held boolean,restricted boolean,
                    environment text,policy_version text,xmin bigint);
                CREATE TABLE finance.cod_discrepancy_revision(id UUID,case_id UUID,obligation_id UUID,revision bigint,decision text);
                CREATE TABLE finance.cod_reconciliation_line(discrepancy_id UUID,obligation_id UUID,collection_id UUID,
                                                            outcome text,exclusion_reason text);
                CREATE TABLE finance.cod_collection(id UUID,obligation_id UUID,courier_id UUID);
                CREATE TABLE finance.cod_cashier_shift_revision(shift_id UUID,revision bigint,station_id UUID,cashier_id UUID)
                """);
        var revision=randomUUID();
        sql.update("INSERT INTO finance.cod_discrepancy_revision VALUES(?,?,?,1,'OPEN')",revision,item.caseId(),item.obligation());
        sql.update("INSERT INTO finance.cod_reconciliation_line VALUES(?,?,?,'EXCLUDED','FINANCIAL_HOLD')",revision,item.obligation(),item.collection());
        sql.update("INSERT INTO finance.cod_collection VALUES(?,?,?)",item.collection(),item.obligation(),courier.actor());
        sql.update("INSERT INTO finance.cod_cashier_shift_revision VALUES(?,1,?,?)",item.shift(),item.station(),cashier.actor());
        control(null,1,false);
        control(item.obligation(),1,true);
        var file=folder.resolve("reviewed.json");
        Files.writeString(file,JsonMapper.builder().build().writeValueAsString(List.of(item)));
        env.setProperty("finance.unified.correction-file",file.toString());
        env.setProperty("finance.reconciliation.corrections.enabled","true");
    }

    private void control(UUID obligation,long revision,boolean held) {
        sql.update("""
            INSERT INTO finance.cod_control_revision VALUES(?,?,?,?,?,?,?,false,?,false,'TEST','DEC-19',1)
            """,randomUUID(),randomUUID(),item.beneficiary(),obligation,revision,courier.from(),courier.until(),held);
    }

    @Test void bothAssignmentsRequireTheSameCaseStationAndOriginalCashierKey() {
        assertEquals(item.caseId(),duties.candidate(item.station(),item.collection()));
        assertThrows(Unavailable.class,()->duties.candidate(randomUUID(),item.collection()));
        assertThrows(SecurityException.class,()->item.assigned(new Binding(courier.permission(),Operation.PREVIEW,
                item.station(),item.caseId(),2,null)));
        for (var op:List.of(Operation.CONFIRM,Operation.RECEIPT)) {
            var command=new Binding(cashier.permission(),op,item.station(),item.caseId(),1,item.cashierKey());
            assertEquals(cashier,item.assigned(command));
            assertThrows(SecurityException.class,()->item.assigned(new Binding(cashier.permission(),op,item.station(),
                    item.caseId(),1,randomUUID())));
        }
        assertThrows(SecurityException.class,()->courier.check(courier.until()));
        assertThrows(SecurityException.class,()->new Duty(courier.assignment(),2,courier.actor(),courier.permission(),
                courier.from(),courier.until(),true).check(now));
        assertThrows(SecurityException.class,()->new Case(item.caseId(),item.collection(),item.beneficiary(),item.obligation(),
                item.station(),item.shift(),1,30,randomUUID(),courier,cashier,item.cashierKey()));
    }

    @Test void checksCommittedHoldAndOriginalPartiesAndRemovesAccessBeforeCommit() {
        var offer=new Offer(item.caseId(),1,item.collection(),30,Step.SUBMIT_SHORTAGE);
        tx.executeWithoutResult(status->{
            var holder=TransactionSynchronizationManager.getResource(db);
            assertEquals(courier.actor(),duties.requireCurrent(holder,courier.actor(),preview).actorId());
            assertThrows(SecurityException.class,()->duties.requireCurrent(holder,randomUUID(),preview));
            assertEquals(item.scope(),duties.verify(holder,preview,offer,false));
            assertThrows(Unavailable.class,()->duties.verify(holder,preview,
                    new Offer(item.caseId(),1,item.collection(),31,Step.SUBMIT_SHORTAGE),false));
            sql.update("UPDATE finance.cod_reconciliation_line SET exclusion_reason='DISCREPANCY'");
            assertEquals(item.scope(),duties.verify(holder,preview,offer,false));
            control(item.obligation(),2,false);
            assertThrows(Unavailable.class,()->duties.verify(holder,preview,offer,false));
            var lookup=new Binding(courier.permission(),Operation.RECEIPT,item.station(),item.caseId(),1,randomUUID());
            assertEquals(item.scope(),duties.verify(holder,lookup,offer,true));
            status.setRollbackOnly();
        });
        assertThrows(Unavailable.class,()->tx.executeWithoutResult(status->{
            var holder=TransactionSynchronizationManager.getResource(db);
            assertEquals(item.scope(),duties.locate(holder,preview));
            sql.update("UPDATE finance.cod_collection SET courier_id=?",randomUUID());
            assertThrows(Unavailable.class,()->duties.verify(holder,preview,offer,false));
            env.setProperty("finance.reconciliation.corrections.enabled","false");
        }));
        assertEquals(courier.actor(),sql.queryForObject("SELECT courier_id FROM finance.cod_collection",UUID.class));
    }
}
