package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.ShipmentJourneyFilter;
import java.util.*;
import org.springframework.jdbc.core.ArgumentPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;

final class ShipmentManagementSelection {
    private ShipmentManagementSelection() {}

    static void handover(StringBuilder where,String handover) {
        if ("PICKUP".equals(handover)) where.append(" AND jsonb_typeof(s.quote_snapshot->'pickupSelection')='object'");
        if ("DROP_OFF".equals(handover)) where.append(" AND s.quote_snapshot#>>'{route,dropOffCode}' IS NOT NULL");
    }

    /** Resolve movement facts in bounded batches after applying the same scope as the final read. */
    static void journey(JdbcTemplate jdbc, String from, StringBuilder where, List<Object> args,
                        ShipmentJourneyFilter filter) {
        if (filter==null) return;
        String sql="SELECT s.id,ARRAY(SELECT p.id FROM orders.pilot_parcel p WHERE p.shipment_id=s.id) "+from+where;
        UUID[] matches=jdbc.query(connection->{
            var statement=connection.prepareStatement(sql);
            statement.setFetchSize(100);
            new ArgumentPreparedStatementSetter(args.toArray()).setValues(statement);
            return statement;
        },(ResultSetExtractor<UUID[]>) rows->{
            var ids=new ArrayList<UUID>();
            while (rows.next()) {
                var batch=new LinkedHashMap<UUID,List<UUID>>();
                do {
                    batch.put(rows.getObject(1,UUID.class),List.of((UUID[])rows.getArray(2).getArray()));
                } while (batch.size()<100 && rows.next());
                var matched=filter.matching(Map.copyOf(batch));
                if (!batch.keySet().containsAll(matched)) throw new IllegalStateException("JOURNEY_SCOPE_MISMATCH");
                ids.addAll(matched);
            }
            return ids.toArray(UUID[]::new);
        });
        where.append(" AND s.id=ANY(CAST(? AS uuid[]))");
        args.add(matches);
    }
}
