package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.StationSorting;
import java.util.Map;
import org.springframework.jdbc.datasource.ConnectionHolder;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Private metadata for the existing V102 wrappers; business command/digest stay unchanged. */
final class ReturnPlanningInput {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private ReturnPlanningInput() {}

    static Object read(StationSorting.Access access,Object resource,String environment,String operation,Object input) {
        return "COMMAND".equals(operation)||"REPLAY".equals(operation)?bind(access,resource,environment,input):input;
    }
    static Object bind(StationSorting.Access access,Object resource,String environment,Object input) {
        try {
            var plan=access.returnPlan(resource);
            if(plan==null) return input;
            if(!"TEST".equals(environment)) throw new SecurityException("RETURN_TEST_SCOPE_REQUIRED");
            tools.jackson.databind.JsonNode tree=JSON.valueToTree(input);
            if(!(tree instanceof ObjectNode payload) || payload.has("returnPlan")) throw new SecurityException("RETURN_PRIVATE_BINDING_REQUIRED");
            payload.set("returnPlan",JSON.valueToTree(proof(plan)));
            return payload;
        } catch(RuntimeException|Error failure) {
            if(resource instanceof ConnectionHolder holder) holder.setRollbackOnly();throw failure;
        }
    }

    static Map<String,Object> proof(StationSorting.ReturnPlan plan) {
        var selected=plan.selected();
        var expected=plan.handbacks().stream().map(row->Map.of(
                "parcelId",row.parcel().parcelId(),"designationId",row.designation().id(),
                "designationVersion",row.designation().version(),"receiptId",row.receiptId())).toList();
        return Map.of("actionId",selected.authorization().id(),"revision",selected.authorization().version(),
                "shipmentId",selected.shipmentId(),"expected",expected);
    }
}
