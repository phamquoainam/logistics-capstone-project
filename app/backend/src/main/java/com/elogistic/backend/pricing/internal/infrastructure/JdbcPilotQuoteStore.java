package com.elogistic.backend.pricing.internal.infrastructure;
import com.elogistic.backend.pricing.api.*;
import com.elogistic.backend.pricing.api.PilotQuotes.*;
import com.elogistic.backend.pricing.internal.application.port.PilotQuoteStore;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import javax.crypto.*;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
public final class JdbcPilotQuoteStore implements PilotQuoteStore {
    private static final JsonMapper JSON=JsonMapper.builder().build();private final DataSource source;private final JdbcTemplate jdbc;private final Map<String,SecretKeySpec> keys;private final String active;
    public JdbcPilotQuoteStore(DataSource source,Map<String,byte[]> supplied,String active){
        this(source,supplied,active,false);
    }
    private final boolean serviceBooking;
    public JdbcPilotQuoteStore(DataSource source,Map<String,byte[]> supplied,String active,boolean serviceBooking){
        this.serviceBooking=serviceBooking;
        this.source=source;jdbc=new JdbcTemplate(source);if(supplied==null||supplied.isEmpty()||supplied.size()>16||!supplied.containsKey(active))throw new IllegalArgumentException("PILOT_QUOTE_KEYS_INVALID");Map<String,SecretKeySpec> copy=new HashMap<>();supplied.forEach((id,key)->{if(id==null||!id.matches("[A-Za-z0-9_-]{1,64}")||key==null||key.length!=32||Arrays.equals(key,new byte[32]))throw new IllegalArgumentException("PILOT_QUOTE_KEYS_INVALID");copy.put(id,new SecretKeySpec(key,"HmacSHA256"));});keys=Map.copyOf(copy);this.active=active;}
    private void joined(){if(!TransactionSynchronizationManager.isActualTransactionActive()||!TransactionSynchronizationManager.hasResource(source))throw new IllegalStateException("PILOT_QUOTE_ADMISSION_TRANSACTION_REQUIRED");}
    @Override public String canonical(Request input){return JSON.writeValueAsString(input);}
    @Override public String activeKey(){return active;}
    @Override public byte[] fingerprint(String kid,UUID owner,String input){if(owner==null||input==null||!keys.containsKey(kid))throw new IllegalArgumentException("PILOT_QUOTE_FINGERPRINT_INVALID");try{var mac=Mac.getInstance("HmacSHA256");mac.init(keys.get(kid));for(String v:List.of("pricing-pilot-quote-v1",kid,owner.toString(),input)){byte[] bytes=v.getBytes(StandardCharsets.UTF_8);try{mac.update(ByteBuffer.allocate(4).putInt(bytes.length).array());mac.update(bytes);}finally{Arrays.fill(bytes,(byte)0);}}return mac.doFinal();}catch(java.security.GeneralSecurityException failure){throw new IllegalStateException("PILOT_QUOTE_PROTECTION_UNAVAILABLE");}}
    @Override public void lockOwner(UUID owner){joined();jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(CAST(? AS text),730020))",(r,n)->0,owner.toString());}
    @Override public Rules rules(Instant now){joined();var values=jdbc.query("SELECT version,intra_first_vnd,intra_step_vnd,inter_first_vnd,inter_step_vnd,step_grams,volumetric_divisor,max_parcels,max_actual_grams,max_dimension_mm,max_girth_mm,quote_ttl_seconds,tax_treatment,to_jsonb(t)->>'local_first_vnd',to_jsonb(t)->>'local_step_vnd' FROM pricing.pilot_tariff_version t WHERE service_code='ROAD_STANDARD' AND effective_from=(SELECT max(effective_from) FROM pricing.pilot_tariff_version WHERE service_code='ROAD_STANDARD' AND effective_from<=? AND (effective_to IS NULL OR effective_to>?))",this::readRules,Timestamp.from(now),Timestamp.from(now));if(values.size()!=1)throw new PilotQuoteFailure(PilotQuoteFailure.Code.PILOT_DISABLED);return values.getFirst();}
    private Rules readRules(ResultSet r,int row)throws SQLException {
        var local=serviceBooking && r.getString(14)!=null && r.getString(15)!=null
            ? new LocalRate(r.getLong(14),r.getLong(15)) : null;
        return new Rules(r.getString(1),r.getLong(2),r.getLong(3),r.getLong(4),r.getLong(5),r.getInt(6),
            r.getInt(7),r.getInt(8),r.getInt(9),r.getInt(10),r.getInt(11),r.getInt(12),r.getString(13),local);
    }
    boolean serviceBookingEnabled() { return serviceBooking; }

    @Override public Map<RoadService,Rules> dropOffOffers(Instant now) {
        joined();
        if (!serviceBooking) return Map.of();
        var offers = new EnumMap<RoadService,Rules>(RoadService.class);
        var cards = jdbc.query("""
            SELECT service_code,version FROM pricing.pilot_tariff_version t
            WHERE service_code IN ('ROAD_ECO','ROAD_EXPRESS') AND effective_from=(
              SELECT max(effective_from) FROM pricing.pilot_tariff_version
              WHERE service_code=t.service_code AND effective_from<=? AND (effective_to IS NULL OR effective_to>?))
            """, (r,n)->Map.entry(RoadService.valueOf(r.getString(1)),r.getString(2)),Timestamp.from(now),Timestamp.from(now));
        for (var card:cards) {
            var rules=issuedRules(card.getValue(),now).orElseThrow(()->new PilotQuoteFailure(PilotQuoteFailure.Code.PILOT_DISABLED));
            if (offers.put(card.getKey(),rules)!=null) throw new PilotQuoteFailure(PilotQuoteFailure.Code.PILOT_DISABLED);
        }
        return Map.copyOf(offers);
    }

    @Override public Optional<Rules> issuedRules(String version,Instant issuedAt){
        joined();
        return jdbc.query("SELECT version,intra_first_vnd,intra_step_vnd,inter_first_vnd,inter_step_vnd,step_grams,volumetric_divisor,max_parcels,max_actual_grams,max_dimension_mm,max_girth_mm,quote_ttl_seconds,tax_treatment,to_jsonb(t)->>'local_first_vnd',to_jsonb(t)->>'local_step_vnd' FROM pricing.pilot_tariff_version t WHERE version=? AND effective_from<=? AND (effective_to IS NULL OR effective_to>?)",this::readRules,version,Timestamp.from(issuedAt),Timestamp.from(issuedAt)).stream().findFirst();
    }
    /** Select a fixed statement by method. Legacy inserts never reference a future column. */
    enum QuoteInsert {
        PERSONAL("id,owner_id,draft_id,draft_version,tariff_version,coverage_version,origin_code,destination_code,classification,drop_off_code,parcel_facts,fee_lines,total_vnd,created_at,expires_at,operation_key,fingerprint_key_id,fingerprint,ordinary_goods_confirmed",
                "?,?,?,?,?,?,?,?,?,?,CAST(? AS jsonb),CAST(? AS jsonb),?,?,?,?,?,?,TRUE"),
        BUSINESS("id,owner_type,organization_id,facility_id,creator_account_id,organization_preparation_id,organization_preparation_version,draft_version,contract_id,contract_version,tariff_version,coverage_version,origin_code,destination_code,classification,drop_off_code,parcel_facts,fee_lines,total_vnd,created_at,expires_at,operation_key,fingerprint_key_id,fingerprint,ordinary_goods_confirmed",
                "?,'BUSINESS',?,?,?,?,?,?,?,?,?,?,?,?,?,?,?::jsonb,?::jsonb,?,?,?,?,?,?,TRUE");

        private final String dropOff;
        private final String pickup;
        private final String cod;
        private final String pickupCod;

        QuoteInsert(String columns, String values) {
            String prefix = "INSERT INTO pricing.pilot_quote(" + columns;
            dropOff = prefix + ") VALUES (" + values + ")";
            pickup = prefix + ",pickup_selection) VALUES (" + values + ",?::jsonb)";
            pickupCod = prefix + ",pickup_selection,cod_selection) VALUES (" + values + ",?::jsonb,?::jsonb)";
            cod = prefix + ",cod_selection) VALUES (" + values + ",?::jsonb)";
        }

        int write(JdbcTemplate db, PickupSelection selection, BusinessQuotes.CodSelection terms, Object... values) {
            if (terms != null) {
                Object[] bound = Arrays.copyOf(values, values.length + (selection == null ? 1 : 2));
                if (selection != null) bound[values.length] = pickupJson(selection);
                bound[bound.length-1] = JSON.writeValueAsString(terms);
                return db.update(selection == null ? cod : pickupCod, bound);
            }
            if (selection == null) return db.update(dropOff, values);
            Object[] bound = Arrays.copyOf(values, values.length + 1);
            bound[values.length] = JSON.writeValueAsString(selection);
            return db.update(pickup, bound);
        }
    }

    private static String pickupJson(PickupSelection selected) {
        return selected == null ? null : JSON.writeValueAsString(selected);
    }

    static PickupSelection readPickup(ResultSet row) throws SQLException {
        // V20/V26 records remain readable on the original schemas. V88 enforces the XOR.
        if (row.getString("drop_off_code") != null) return null;
        String raw = row.getString("pickup_selection");
        if (raw != null) {
            var selected = JSON.readValue(raw, PickupSelection.class);
            if (selected != null && selected.areaCode().equals(row.getString("origin_code"))
                    && JSON.readTree(raw).equals(JSON.readTree(pickupJson(selected)))) return selected;
        }
        throw new IllegalStateException("PILOT_QUOTE_SNAPSHOT_INVALID");
    }

    private static Quote row(ResultSet r,int ignored)throws SQLException{try{return new Quote(r.getObject("id",UUID.class),r.getObject("owner_id",UUID.class),r.getObject("draft_id",UUID.class),r.getLong("draft_version"),r.getString("tariff_version"),new Route(r.getString("coverage_version"),r.getString("origin_code"),r.getString("destination_code"),r.getString("classification"),r.getString("drop_off_code")),Arrays.asList(JSON.readValue(r.getString("parcel_facts"),Parcel[].class)),Arrays.asList(JSON.readValue(r.getString("fee_lines"),Line[].class)),r.getLong("total_vnd"),"SIMULATION_NOT_TAX_INVOICE",r.getTimestamp("created_at").toInstant(),r.getTimestamp("expires_at").toInstant(),r.getObject("consumed_by",UUID.class),JdbcPilotQuoteStore.readPickup(r),JdbcBusinessQuotes.selection(r));}catch(RuntimeException invalid){throw new IllegalStateException("PILOT_QUOTE_SNAPSHOT_INVALID");}}
    @Override public Optional<Stored> byKey(UUID owner,UUID key){joined();return jdbc.query("SELECT * FROM pricing.pilot_quote WHERE owner_type='PERSONAL' AND owner_id=? AND operation_key=?",(r,n)->new Stored(row(r,n),r.getString("fingerprint_key_id"),r.getBytes("fingerprint")),owner,key).stream().findFirst();}
    @Override public Optional<Quote> find(UUID owner,UUID id,boolean lock){joined();return jdbc.query("SELECT * FROM pricing.pilot_quote WHERE owner_type='PERSONAL' AND owner_id=? AND id=?"+(lock?" FOR UPDATE":""),JdbcPilotQuoteStore::row,owner,id).stream().findFirst();}
    @Override public void insert(Quote q,UUID key,String kid,byte[] hash){joined();var r=q.route();if(JdbcPilotQuoteStore.QuoteInsert.PERSONAL.write(jdbc, q.pickupSelection(), q.codSelection(),
                q.id(),q.accountId(),q.draftId(),q.draftVersion(),q.tariffVersion(),r.datasetVersion(),r.originCode(),r.destinationCode(),r.classification(),r.dropOffCode(),JSON.writeValueAsString(q.parcels()),JSON.writeValueAsString(q.feeLines()),q.totalVnd(),Timestamp.from(q.createdAt()),Timestamp.from(q.expiresAt()),key,kid,hash)!=1)throw new IllegalStateException("PILOT_QUOTE_WRITE_REQUIRED");}
    @Override public void consume(UUID owner,UUID id,UUID shipment,Instant now){joined();if(jdbc.update("UPDATE pricing.pilot_quote SET consumed_by=?,consumed_at=? WHERE owner_id=? AND id=? AND consumed_by IS NULL AND expires_at>?",shipment,Timestamp.from(now),owner,id,Timestamp.from(now))!=1)throw new PilotQuoteFailure(PilotQuoteFailure.Code.QUOTE_CONSUMED);}
    @Override public String toString(){return "JdbcPilotQuoteStore[redacted]";}
}
