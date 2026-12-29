package com.elogistic.backend.pricing.internal.infrastructure;

import com.elogistic.backend.pricing.api.*;
import com.elogistic.backend.pricing.api.BusinessQuotes.*;
import com.elogistic.backend.pricing.internal.domain.RoadTariffCalculation;
import com.elogistic.backend.pricing.internal.domain.PickupPricing;
import java.security.MessageDigest;
import java.sql.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import static com.elogistic.backend.pricing.api.PilotQuoteFailure.Code.*;

/** Joins the workflow's Identity/Merchant transaction and existing tariff arithmetic. */
public final class JdbcBusinessQuotes implements BusinessQuotes {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final DataSource source;private final JdbcTemplate jdbc;private final JdbcPilotQuoteStore protection;private final Clock clock;private final boolean enabled;
    private final PickupPricing pickup;
    private final CodPolicy cod;
    public JdbcBusinessQuotes(DataSource source,JdbcPilotQuoteStore protection,Clock clock,boolean enabled) {
        this(source,protection,clock,enabled,PickupPricing.disabled(),null);
    }
    public JdbcBusinessQuotes(DataSource source,JdbcPilotQuoteStore protection,Clock clock,boolean enabled,CodPolicy cod) {
        this(source,protection,clock,enabled,PickupPricing.disabled(),cod);
    }
    public JdbcBusinessQuotes(DataSource source,JdbcPilotQuoteStore protection,Clock clock,boolean enabled,PickupPricing pickup) {
        this(source,protection,clock,enabled,pickup,null);
    }
    public JdbcBusinessQuotes(DataSource source,JdbcPilotQuoteStore protection,Clock clock,boolean enabled,
                              PickupPricing pickup,CodPolicy cod) {
        this.pickup=Objects.requireNonNull(pickup);
        this.source=source;this.jdbc=new JdbcTemplate(source);this.protection=protection;
        this.clock=clock;this.enabled=enabled;this.cod=cod;
    }
    private CodPolicy codPolicy() {
        if (cod==null) throw fail(PILOT_DISABLED);
        return cod;
    }
    private static CodSelection selection(ResultSet row) throws SQLException {
        // V87–V90 predate COD. A row after V91 must not lose its selection when the policy is off.
        var columns = row.getMetaData();
        for (int i=1; i<=columns.getColumnCount(); i++) {
            if (!"cod_selection".equals(columns.getColumnLabel(i))) continue;
            var raw=row.getString(i);
            if (raw==null) return null;
            var result=JSON.readValue(raw,CodSelection.class);
            if (result==null) throw fail(PILOT_DISABLED);
            return result;
        }
        return null;
    }
    private static PilotQuoteFailure fail(PilotQuoteFailure.Code c){return new PilotQuoteFailure(c);}
    private UUID org(Access a){a.requireCurrent();if(!enabled)throw fail(PILOT_DISABLED);if(!TransactionSynchronizationManager.isActualTransactionActive()||!TransactionSynchronizationManager.hasResource(source))throw new IllegalStateException("BUSINESS_QUOTE_ADMISSION_REQUIRED");return a.organizationId();}
    private void permit(Access a,UUID facility){org(a);a.requirePermission("shipment.draft.read",facility);a.requirePermission("shipment.quote",facility);}
    @Override public Optional<Contract> contract(Access a){return jdbc.query("SELECT id,organization_id,version,tariff_version,state,effective_from,effective_to FROM pricing.organization_pilot_contract WHERE organization_id=? ORDER BY version DESC LIMIT 1",(r,n)->new Contract(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getLong(3),r.getString(4),r.getString(5),r.getTimestamp(6).toInstant(),r.getTimestamp(7)==null?null:r.getTimestamp(7).toInstant()),org(a)).stream().findFirst();}
    private Contract active(Access a){var c=contract(a).orElseThrow(()->fail(PILOT_DISABLED));Instant now=clock.instant();if(!c.state().equals("ACTIVE")||now.isBefore(c.effectiveFrom())||(c.effectiveTo()!=null&&!now.isBefore(c.effectiveTo())))throw fail(PILOT_DISABLED);return c;}
    @Override public PilotQuotes.Rules rules(Access a){var c=active(a);return protection.issuedRules(c.tariffVersion(),clock.instant()).orElseThrow(()->fail(PILOT_DISABLED));}
    private boolean supplemented(Contract c,String tariff,Instant issued,Instant now) {
        return protection.serviceBookingEnabled() && Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT FROM pricing.organization_contract_service
             WHERE contract_id=? AND contract_version=? AND organization_id=? AND tariff_version=?
               AND effective_from<=? AND effective_to>?)
            """,Boolean.class,c.id(),c.version(),c.organizationId(),tariff,Timestamp.from(issued),Timestamp.from(now)));
    }
    @Override public Map<RoadService,PilotQuotes.Rules> dropOffOffers(Access a) {
        var offers=contractOffers(active(a),clock.instant());
        a.requireCurrent();
        return offers;
    }
    private Map<RoadService,PilotQuotes.Rules> contractOffers(Contract c, Instant now) {
        if (!protection.serviceBookingEnabled()) return Map.of();
        // A later public publication must not replace or hide an effective supplement.
        var rows=jdbc.query("""
                SELECT service_code,tariff_version FROM pricing.organization_contract_service
                WHERE (contract_id,contract_version,organization_id)=(?,?,?)
                  AND effective_from<=? AND effective_to>?
                """,(r,n)->Map.entry(RoadService.valueOf(r.getString(1)),r.getString(2)),
                c.id(),c.version(),c.organizationId(),Timestamp.from(now),Timestamp.from(now));
        var offers=new EnumMap<RoadService,PilotQuotes.Rules>(RoadService.class);
        for (var row:rows) {
            var rules=protection.issuedRules(row.getValue(),now).orElseThrow(()->fail(PILOT_DISABLED));
            if (offers.put(row.getKey(),rules)!=null) throw fail(PILOT_DISABLED);
        }
        return Map.copyOf(offers);
    }
    private Quote row(ResultSet r,int ignored)throws SQLException{return new Quote(r.getObject("id",UUID.class),r.getObject("organization_id",UUID.class),r.getObject("facility_id",UUID.class),r.getObject("creator_account_id",UUID.class),r.getObject("organization_preparation_id",UUID.class),r.getLong("organization_preparation_version"),r.getObject("contract_id",UUID.class),r.getLong("contract_version"),r.getString("tariff_version"),new PilotQuotes.Route(r.getString("coverage_version"),r.getString("origin_code"),r.getString("destination_code"),r.getString("classification"),r.getString("drop_off_code")),Arrays.asList(JSON.readValue(r.getString("parcel_facts"),PilotQuotes.Parcel[].class)),Arrays.asList(JSON.readValue(r.getString("fee_lines"),PilotQuotes.Line[].class)),r.getLong("total_vnd"),"SIMULATION_NOT_TAX_INVOICE",r.getTimestamp("created_at").toInstant(),r.getTimestamp("expires_at").toInstant(),r.getObject("consumed_by",UUID.class),selection(r),JdbcPilotQuoteStore.readPickup(r));}
    @Override public Quote get(Access a,UUID id){var rows=jdbc.query("SELECT * FROM pricing.pilot_quote WHERE owner_type='BUSINESS' AND organization_id=? AND id=?",this::row,org(a),id);if(rows.size()!=1)throw fail(RESOURCE_NOT_FOUND);Quote q=rows.getFirst();permit(a,q.facilityId());
        if(q.codSelection()!=null) codPolicy().requireReadable(a,q);
        a.requireCurrent();return q;}
    private record Receipt(UUID target,UUID facility,long expected,String kid,byte[] hash){}
    private Optional<Receipt> prior(Access a,UUID key){return jdbc.query("SELECT target_id,facility_id,expected_version,fingerprint_key_id,fingerprint FROM pricing.organization_quote_receipt WHERE organization_id=? AND actor_account_id=? AND operation_key=?",(r,n)->new Receipt(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getLong(3),r.getString(4),r.getBytes(5)),org(a),a.actorAccountId(),key).stream().findFirst();}
    private byte[] hash(Access a,String kid,Request request){return protection.fingerprint(kid,a.actorAccountId(),JSON.writeValueAsString(List.of("BUSINESS_QUOTE_V1",org(a),request)));}
    private void one(int n){if(n!=1)throw new IllegalStateException("BUSINESS_QUOTE_ATOMIC_EVIDENCE_REQUIRED");}
    @Override public Quote create(Access a,Request in,UUID key){
        if(in==null||in.preparationId()==null||in.preparationVersion()<1||key==null||in.route()==null)throw fail(VALIDATION_FAILED);permit(a,in.facilityId());
        if(!in.ordinaryGoodsConfirmed())throw fail(ORDINARY_GOODS_REQUIRED);
        PickupPricing.requireMethod(in.route(), in.pickup());
        if (in.codAmountVnd()!=null) {
            codPolicy();
            a.requirePermission("shipment.draft.write",in.facilityId());
            a.requirePermission("shipment.book",in.facilityId());
            a.requirePermission("shipment.finance.read",in.facilityId());
            a.requireCurrent();
        }
        var old=prior(a,key);if(old.isPresent()){var r=old.get();permit(a,r.facility());byte[] actual=hash(a,r.kid(),in);try{if(!MessageDigest.isEqual(actual,r.hash()))throw fail(IDEMPOTENCY_CONFLICT);}finally{Arrays.fill(actual,(byte)0);Arrays.fill(r.hash(),(byte)0);}return get(a,r.target());}
        var c=active(a);
        if ("LOCAL".equals(in.route().classification()) && (in.pickup()!=null || in.codAmountVnd()!=null)) throw fail(UNSUPPORTED_ROUTE);
        if (in.serviceCode()!=null || "LOCAL".equals(in.route().classification()))
            Objects.requireNonNullElse(in.serviceCode(),RoadService.ROAD_STANDARD).requireOutbound(in.route(),in.pickup()!=null);
        Instant now=clock.instant().truncatedTo(ChronoUnit.MICROS);
        var rules=in.serviceCode()==null ? protection.issuedRules(c.tariffVersion(),now).orElseThrow(()->fail(PILOT_DISABLED))
                : contractOffers(c,now).get(in.serviceCode());
        if (rules==null) throw fail(UNSUPPORTED_ROUTE);
        List<PilotQuotes.Line> lines;
        try{lines=RoadTariffCalculation.calculate(rules,in.route().classification(),in.parcels());}catch(IllegalArgumentException invalid){throw fail(PARCEL_NOT_ELIGIBLE);}
        long total=0;for(var l:lines)total=Math.addExact(total,l.feeVnd());UUID target=UUID.randomUUID();var route=in.route();String kid=protection.activeKey();
        var schedule = pickup.issue(a, route, in.pickup(), rules, now);
        if (schedule != null) {
            if (in.codAmountVnd() != null) throw fail(VALIDATION_FAILED);
            total = Math.addExact(total, schedule.surchargeVnd());
        }
        Instant expires=now.plusSeconds(rules.ttlSeconds());
        CodSelection selected=null;
        if(in.codAmountVnd()!=null){
            var priced=new Quote(target,org(a),in.facilityId(),a.actorAccountId(),in.preparationId(),
                    in.preparationVersion(),c.id(),c.version(),rules.version(),route,in.parcels(),lines,total,
                    "SIMULATION_NOT_TAX_INVOICE",now,expires,null);
            selected=Objects.requireNonNull(codPolicy().issue(a,priced,in.codAmountVnd(),now));
            if(selected.amountVnd()!=in.codAmountVnd())throw fail(VALIDATION_FAILED);
        }
        byte[] hash=hash(a,kid,in);
        try{
            var args=new ArrayList<Object>(Arrays.asList(target,org(a),in.facilityId(),a.actorAccountId(),
                    in.preparationId(),in.preparationVersion(),in.preparationVersion(),c.id(),c.version(),rules.version(),
                    route.datasetVersion(),route.originCode(),route.destinationCode(),route.classification(),route.dropOffCode(),
                    JSON.writeValueAsString(in.parcels()),JSON.writeValueAsString(lines),total,Timestamp.from(now),
                    Timestamp.from(expires),key,kid,hash));
            if (selected == null) {
                one(JdbcPilotQuoteStore.QuoteInsert.BUSINESS.write(jdbc, schedule, args.toArray()));
            } else {
                one(JdbcPilotQuoteStore.QuoteInsert.BUSINESS.writeCod(jdbc, selected, args.toArray()));
            }
            one(jdbc.update("INSERT INTO pricing.organization_quote_receipt VALUES(?,?,?,?,?,?,?,?,?)",org(a),a.actorAccountId(),key,in.facilityId(),target,in.preparationVersion(),kid,hash,Timestamp.from(now)));
        }finally{Arrays.fill(hash,(byte)0);}
        var issued=get(a,target);
        if (!Objects.equals(issued.pickupSelection(),schedule) || !Objects.equals(issued.codSelection(),selected)) throw fail(PILOT_DISABLED);
        if (selected!=null) codPolicy().requireBookable(a,issued,clock.instant());
        a.meaningfulAction();
        return issued;
    }
    @Override public UUID receipt(Access a,UUID key){var r=prior(a,key).orElseThrow(()->fail(RESOURCE_NOT_FOUND));permit(a,r.facility());return get(a,r.target()).id();}
    @Override public boolean usable(Access a,Quote q){permit(a,q.facilityId());var c=contract(a);Instant now=clock.instant();
        if (q.codSelection()!=null) {
            if(q.consumedBy()!=null || now.isBefore(q.createdAt()) || !now.isBefore(q.expiresAt()))return false;
            codPolicy().requireBookable(a,q,now);
        }
        return q.consumedBy()==null&&!now.isBefore(q.createdAt())&&now.isBefore(q.expiresAt())&&c.isPresent()&&c.get().state().equals("ACTIVE")&&c.get().id().equals(q.contractId())&&c.get().version()==q.contractVersion()&&(c.get().tariffVersion().equals(q.tariffVersion())||supplemented(c.get(),q.tariffVersion(),q.createdAt(),now))&&!now.isBefore(c.get().effectiveFrom())&&(c.get().effectiveTo()==null||now.isBefore(c.get().effectiveTo()))
            && (q.pickupSelection() == null ? q.route().dropOffCode() != null
                : protection.issuedRules(q.tariffVersion(),q.createdAt()).filter(r ->
                    pickup.valid(a,q.route(),q.pickupSelection(),r,now,q.createdAt(),q.expiresAt(),q.parcels(),
                            q.feeLines(),q.totalVnd(),q.taxTreatment())).isPresent());}
    @Override public Quote consume(Access a,UUID id,UUID preparation,long version,UUID shipment){
        Quote q=get(a,id);a.requirePermission("shipment.book",q.facilityId());if(!q.creatorAccountId().equals(a.actorAccountId()))throw fail(RESOURCE_NOT_FOUND);
        if(!q.preparationId().equals(preparation)||q.preparationVersion()!=version)throw fail(PRECONDITION_STALE);
        if(q.consumedBy()!=null)throw fail(QUOTE_CONSUMED);if(!usable(a,q)|| (q.pickupSelection() == null && protection.issuedRules(q.tariffVersion(),q.createdAt()).filter(r->
                pickup.valid(a,q.route(),null,r,clock.instant(),q.createdAt(),q.expiresAt(),q.parcels(),
                        q.feeLines(),q.totalVnd(),q.taxTreatment())).isEmpty()))throw fail(QUOTE_EXPIRED);
        Instant now=clock.instant().truncatedTo(ChronoUnit.MICROS);
        if(q.codSelection()!=null) codPolicy().requireBookable(a,q,now);
        if(jdbc.update("UPDATE pricing.pilot_quote SET consumed_by=?,consumed_at=? WHERE owner_type='BUSINESS' AND organization_id=? AND id=? AND consumed_by IS NULL AND expires_at>?",shipment,Timestamp.from(now),org(a),id,Timestamp.from(now))!=1)throw fail(QUOTE_CONSUMED);
        return get(a,id);
    }
}
