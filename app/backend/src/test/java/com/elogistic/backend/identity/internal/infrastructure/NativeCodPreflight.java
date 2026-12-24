package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.StationDeliveryRelease.Reference;
import com.elogistic.backend.orders.api.StationParcelReads.Label;
import com.elogistic.backend.workflow.internal.BusinessCodBrowserConfiguration;
import java.time.Instant;
import java.util.*;
import tools.jackson.databind.JsonNode;

/** Private overlay 09 only. Same native login, same Release, no write or new worker. */
final class NativeCodPreflight {
    @FunctionalInterface interface Read { JsonNode get(String path) throws Exception; }

    static void requireQuote(Instant from, Instant until) {
        if (!BusinessCodBrowserConfiguration.START.equals(from) || !BusinessCodBrowserConfiguration.END.equals(until))
            throw new IllegalStateException("ORIGINAL_COD_QUOTE_REQUIRED");
    }

    private static boolean number(JsonNode n,long expected) {
        return n != null && n.isIntegralNumber() && n.canConvertToLong() && n.asLong()==expected;
    }
    private static boolean text(JsonNode n,Object expected) {
        return n != null && n.isString() && n.asString().equals(expected.toString());
    }
    private static void common(JsonNode response,Reference ref,UUID shipment,int fields) {
        if(response==null || !response.isObject() || response.size()!=fields ||
                !text(response.get("assignmentId"),ref.assignmentId()) ||
                !number(response.get("assignmentVersion"),ref.assignmentVersion()) ||
                !text(response.get("shipmentId"),shipment))
            throw new IllegalStateException("COD_ASSIGNMENT_OR_SHIPMENT_CHANGED");
    }
    static void verify(Reference ref, List<Label> labels, Instant deadline,
                       NativeCodCohortProof.Original original, Read get) throws Exception {
        UUID shipment = NativeCodCohortProof.shipment(labels);
        if (original == null || !shipment.equals(original.shipment()))
            throw new IllegalStateException("ORIGINAL_COD_SHIPMENT_REQUIRED");
        requireQuote(original.from(),original.until());
        String path = "/api/v1/courier/delivery-assignments/"+ref.assignmentId()+"/shipments/"+shipment;
        String version="?assignmentVersion="+ref.assignmentVersion();
        for(var label:labels) {
            current(deadline);
            var mode = get.get(path+"/collection-mode"+version+"&parcelId="+label.parcelId());
            common(mode,ref,shipment,5);
            if(!text(mode.get("parcelId"),label.parcelId()) || !text(mode.get("mode"),"COD"))
                throw new IllegalStateException("COD_LABEL_MODE_REQUIRED");
        }
        current(deadline);
        var amount = get.get(path+"/cod"+version);
        common(amount,ref,shipment,12);
        var ids=amount.path("parcelIds");
        if (!ids.isArray() || ids.size()!=2 || !amount.path("attemptId").isNull() ||
                !amount.path("attemptVersion").isNull() || !number(amount.get("expectedVnd"),original.amountVnd()) ||
                !text(amount.get("currency"),"VND") || !text(amount.get("method"),"SIMULATED_CASH") ||
                !text(amount.get("policyVersion"),"BUSINESS_COD_CASH_V1") ||
                !number(amount.get("obligationVersion"),1) || !text(amount.get("obligationId"),original.obligation()))
            throw new IllegalStateException("FRESH_TEST_COD_AMOUNT_REQUIRED");
        for(var label:labels) if (!text(ids.get(0),label.parcelId()) && !text(ids.get(1),label.parcelId()))
            throw new IllegalStateException("COD_PARCEL_SET_CHANGED");
        current(deadline);
    }
    private static void current(Instant deadline) {
        Instant now=Instant.now();
        if (!now.isBefore(deadline) || !now.isBefore(BusinessCodBrowserConfiguration.END)
                || now.isBefore(BusinessCodBrowserConfiguration.START))
            throw new IllegalStateException("COD_WINDOW_EXPIRED");
    }
}
