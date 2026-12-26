package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.customer.CustomerAdmission;
import com.elogistic.backend.identity.api.customer.CustomerRequestContext;
import com.elogistic.backend.merchant.api.customer.BusinessWorkspaces;
import com.elogistic.backend.orders.api.CustomerCancellations;
import com.elogistic.backend.workflow.internal.CustomerShipmentActionAdmission;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;

/** Explicit isolated D composition only. The Customer filter authenticates each command and lookup. */
@RestController
@Profile("customer & postgres & identity & pre-intake-test & !prod & !production & !demo & !migration")
public final class CustomerCancellationHttp {
    private static final String PERSONAL="/api/v1/customer/shipments/{shipment}/cancellation";
    private static final String BUSINESS="/api/v1/merchant-organizations/{organization}/shipments/{shipment}/cancellation";
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final CustomerShipmentActionAdmission actions;
    private final CustomerRequestContext requests;
    private final CustomerCancellations orders;
    private final String origin;

    public CustomerCancellationHttp(DataSource db, CustomerAdmission admission, BusinessWorkspaces merchants,
                                    CustomerRequestContext requests, CustomerCancellations orders, Environment env) {
        if (!"TEST".equals(env.getProperty("shipping.pilot.environment"))
                || !"SANDBOX".equals(env.getProperty("customer.rollout"))) throw new IllegalStateException();
        actions=new CustomerShipmentActionAdmission(db,admission,merchants);
        this.requests=requests;
        this.orders=orders;
        origin=env.getRequiredProperty("identity.security.origin");
    }

    @PostMapping({PERSONAL,BUSINESS})
    public ResponseEntity<?> cancel(@PathVariable String shipment, @PathVariable(required=false) String organization,
                                     HttpServletRequest request) throws IOException {
        return execute(request,shipment,organization,true);
    }

    @GetMapping({PERSONAL,BUSINESS})
    public ResponseEntity<?> status(@PathVariable String shipment, @PathVariable(required=false) String organization,
                                    HttpServletRequest request) throws IOException {
        var origins=Collections.list(request.getHeaders("Origin"));
        if(!request.isSecure() || !origins.isEmpty() && !origins.equals(List.of(origin)))throw problem(403,"ORIGIN_REJECTED");
        if(request.getQueryString()!=null || request.getContentLengthLong()>0
                || request.getHeader("Transfer-Encoding")!=null || request.getInputStream().read()!=-1)
            throw problem(400,"VALIDATION_FAILED");
        var id=id(shipment);
        var saved=actions.readCancellation(requests.current(),organization==null?null:id(organization),id,
                access->orders.status(access,id));
        if(saved.isEmpty())return ResponseEntity.noContent().headers(PublicShipmentTrackingHttp.headers()).build();
        return ResponseEntity.ok().headers(PublicShipmentTrackingHttp.headers()).body(saved.get());
    }

    @PostMapping({PERSONAL+"/receipt",BUSINESS+"/receipt"})
    public ResponseEntity<?> receipt(@PathVariable String shipment, @PathVariable(required=false) String organization,
                                     HttpServletRequest request) throws IOException {
        return execute(request,shipment,organization,false);
    }

    private ResponseEntity<?> execute(HttpServletRequest request,String shipment,String organization,boolean submit)
            throws IOException {
        if (!request.isSecure() || !Collections.list(request.getHeaders("Origin")).equals(List.of(origin)))
            throw problem(403,"ORIGIN_REJECTED");
        var keys=Collections.list(request.getHeaders("Idempotency-Key"));
        if (keys.size()!=1 || request.getQueryString()!=null || request.getContentType()==null
                || !request.getContentType().split(";",2)[0].equalsIgnoreCase("application/json"))
            throw problem(400,"VALIDATION_FAILED");
        var org=organization==null ? null : id(organization);
        var input=parse(request,id(shipment),id(keys.getFirst()),org!=null);
        var command=input.command();
        var receipt=actions.execute(requests.current(),org,input.facility(),command.shipment(),(access,activity)->{
            var saved=orders.receipt(access,command);
            if (!submit || saved.isPresent()) return saved;
            var created=orders.cancel(access,command);
            activity.run();
            return Optional.of(created);
        });
        var headers=PublicShipmentTrackingHttp.headers();
        if (receipt.isEmpty()) return ResponseEntity.noContent().headers(headers).build();
        return ResponseEntity.ok().headers(headers).body(receipt.get());
    }

    private record Input(UUID facility, CustomerCancellations.Command command) {
        @Override public String toString() { return "CancellationInput[redacted]"; }
    }

    private static Input parse(HttpServletRequest request,UUID shipment,UUID key,boolean business) throws IOException {
        var bytes=request.getInputStream().readNBytes(16385);
        try {
            if (bytes.length>16384) throw problem(400,"VALIDATION_FAILED");
            var body=JSON.readTree(bytes);
            if (body==null || !body.isObject() || !body.propertyNames().equals(
                    business ? Set.of("parcelIds","facilityId") : Set.of("parcelIds")))
                throw problem(400,"VALIDATION_FAILED");
            var items=body.get("parcelIds");
            if (!items.isArray() || items.isEmpty()) throw problem(400,"VALIDATION_FAILED");
            var ids=new LinkedHashSet<UUID>();
            for (var item:items) {
                if (!item.isString() || !ids.add(id(item.asString()))) throw problem(400,"VALIDATION_FAILED");
            }
            if (business && !body.get("facilityId").isString()) throw problem(400,"VALIDATION_FAILED");
            return new Input(business ? id(body.get("facilityId").asString()) : null,
                    new CustomerCancellations.Command(shipment,List.copyOf(ids),key));
        } catch (tools.jackson.core.JacksonException invalid) {
            throw problem(400,"VALIDATION_FAILED");
        } finally { Arrays.fill(bytes,(byte)0); }
    }

    private static UUID id(String raw) {
        try {
            UUID value=UUID.fromString(raw);
            if (value.toString().equals(raw) && !value.equals(new UUID(0,0))) return value;
        } catch (IllegalArgumentException ignored) { }
        throw problem(400,"VALIDATION_FAILED");
    }

    @ExceptionHandler({CustomerCancellations.Ineligible.class,SecurityException.class,IllegalStateException.class})
    ResponseEntity<?> failure(RuntimeException failure) {
        if (failure instanceof CustomerCancellations.Ineligible) return error(409,"CANCEL_NOT_ELIGIBLE");
        if (failure instanceof CustomerCancellations.NotVisible) return error(404,"RESOURCE_NOT_FOUND");
        if (failure instanceof SecurityException) return error(403,"AUTHORITY_REQUIRED");
        return switch(String.valueOf(failure.getMessage())) {
            case "CANCEL_KEY_CONFLICT" -> error(409,"IDEMPOTENCY_CONFLICT");
            case "SHIPMENT_CANCELLED" -> error(409,"SHIPMENT_CANCELLED");
            default -> error(503,"CANCEL_SOURCE_UNAVAILABLE");
        };
    }

    private static ResponseEntity<?> error(int status,String code) {
        return ResponseEntity.status(status).headers(PublicShipmentTrackingHttp.headers()).body(Map.of("code",code));
    }
}
