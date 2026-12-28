package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable;
import com.elogistic.backend.finance.internal.infrastructure.FreshCodReviewCoverage.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;

/** Private, versioned BL-501 scenario inputs. The fixture is the sole source for this new
 * Merchant from creation. The third Booking has a payment hold before any collection.
 * Neither an empty query nor an UNPAID flag is an opening ledger. No journal writes here. */
final class BatchOpeningRegister {
    private final UUID org;
    private final Path input;
    private final List<String> opening;
    private final String source;
    private final Instant opened;

    private BatchOpeningRegister(UUID org, Path input, List<String> opening, Instant opened) {
        this.org=org;
        this.input=input;
        this.opening=opening;
        this.opened=opened;
        source=String.join("/",org.toString(),opened.toString(),String.join("/",opening));
    }

    static BatchOpeningRegister open(JdbcTemplate jdbc,UUID org,Path input)throws IOException {
        var lines=List.copyOf(Files.readAllLines(input));
        requireOpening(lines);
        var time=jdbc.queryForObject("""
            SELECT clock_timestamp() FROM merchant.organization m
             WHERE m.id=? AND m.environment='TEST' AND m.state='ACTIVE'
              AND current_database() ~ '^argopost_admin_uat_[a-f0-9]{12}$'
              AND identity.local_staff_environment_matches('TEST')
              AND NOT EXISTS(SELECT FROM finance.cod_obligation)
              AND NOT EXISTS(SELECT FROM finance.pilot_shipping_obligation WHERE organization_id=m.id)
              AND NOT EXISTS(SELECT FROM finance.cod_review_evidence)
              AND NOT EXISTS(SELECT FROM finance.cod_control_revision)
            """,java.sql.Timestamp.class,org);
        var result=new BatchOpeningRegister(org,input,lines,time.toInstant());
        result.checkHistory(jdbc);
        return result;
    }

    static void requireOpening(List<String> lines) {
        if(lines.size()!=5 || !lines.getFirst().equals("BL501-END-TO-END-1,TEST,DEC-19,VND,EXCLUSIVE_FROM_ORIGIN")
                || !lines.get(1).equals("MERCHANT,0_DISPUTES,0_HOLDS,0_RESTRICTIONS"))throw new Unavailable();
        for(int i=1;i<=3;i++) {
            var row=i+",0_DISPUTES,"+(i==3?"1_HOLD":"0_HOLDS")+",0_RESTRICTIONS,0_PAID,0_ADJUSTED,0_DEDUCTED";
            if(!lines.get(i+1).equals(row))throw new Unavailable();
        }
    }

    void checkHistory(JdbcTemplate jdbc) {
        try {
            if(!opening.equals(Files.readAllLines(input)))throw new Unavailable();
        } catch(IOException ex){throw new Unavailable();}
        // Independent register is invalid if any external writer records a claim or money change.
        if(!Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT NOT EXISTS(SELECT FROM orders.organization_claim_intake WHERE organization_id=?)
               AND NOT EXISTS(SELECT FROM finance.freight_transaction)
               AND NOT EXISTS(SELECT FROM finance.cod_settlement)
               AND NOT EXISTS(SELECT FROM finance.cod_discrepancy_revision)
               AND NOT EXISTS(SELECT FROM finance.cod_reconciliation_period)
            """,Boolean.class,org)))throw new Unavailable();
    }

    List<ReviewedSources> review(JdbcTemplate jdbc,List<CommittedRemittance> items,LocalDate day,
                                LinkedHashMap<UUID,String> origins) {
        checkHistory(jdbc);
        if(items.size()!=3 || origins.size()!=3 || !Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT count(*)=3 AND bool_and(kind='COVERAGE' AND recorded_at>=? AND organization_id=?)
                  AND NOT EXISTS (SELECT FROM finance.cod_control_revision) FROM finance.cod_review_evidence
                """,Boolean.class,java.sql.Timestamp.from(opened),org)))throw new Unavailable();
        var zone=SettlementTestConfiguration.ZONE;
        if(!day.equals(opened.atZone(zone).toLocalDate()))throw new Unavailable();
        // Document validity spans the simulated next-day review. Actor leases use only real time.
        var until=day.plusDays(2).atStartOfDay(zone).toInstant();
        var common=new ControlsFile(reference(source,opening.get(1)),false,false,false);
        var files=new ArrayList<ReviewedSources>();
        for(var entry:origins.entrySet()){
            var item=items.stream().filter(i->i.obligation().equals(entry.getKey())).findFirst().orElseThrow();
            if(!org.equals(item.organization()) || item.collectedVnd()!=345678 || item.bookedFreightVnd()<=0
                    || !day.equals(item.closedAt().atZone(zone).toLocalDate()))throw new Unavailable();
            String row=opening.get(files.size()+2);
            String original=String.join("/",source,row,entry.getValue(),item.shipment().toString(),
                    item.obligation().toString(),item.freight().toString(),Long.toString(item.bookedFreightVnd()),
                    item.collection().toString(),item.request().toString(),item.countReceipt().toString(),day.toString());
            files.add(new ReviewedSources(item.shipment(),item.obligation(),day,until,
                    reference(original,"restrictions"),reference(original,"payments"),reference(original,"deductions"),
                    new ControlsFile(reference(original,"control"),false,row.contains(",1_HOLD,"),false),common,
                    new BalanceFile(reference(original,"balance"),item.bookedFreightVnd(),0,0)));
        }
        return List.copyOf(files);
    }

    private static DocumentReference reference(String source,String kind) {
        return new DocumentReference(UUID.randomUUID(),1,FreshCodReviewCoverage.digest(source+"/"+kind));
    }
}
