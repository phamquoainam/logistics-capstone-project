package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.merchant.api.NetworkCoverageReads;
import com.elogistic.backend.pricing.api.NetworkTariffAvailability;
import com.elogistic.backend.workflow.internal.application.port.PublicShippingReads;
import jakarta.servlet.http.*;
import java.util.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Exact public redaction, using one physical read-only snapshot shared by all owning readers. */
@RestController @Profile("customer & identity")
public final class PublicNetworkHttp {
    public record Decision(boolean available,boolean quoteEligible,String reasonCode,String datasetVersion,String serviceCode,UUID originSiteId,UUID destinationSiteId,UUID linkId,Long linkVersion){}
    private final PublicShippingReads read;private final NetworkCoverageReads coverage;private final NetworkTariffAvailability tariffs;private final String origin;
    public PublicNetworkHttp(PublicShippingReads read,NetworkCoverageReads coverage,NetworkTariffAvailability tariffs,@Value("${identity.security.origin}")String origin){this.read=read;this.coverage=coverage;this.tariffs=tariffs;this.origin=origin;}
    private void boundary(HttpServletRequest request,HttpServletResponse response){response.setHeader("X-Request-Id",UUID.randomUUID().toString());var origins=Collections.list(request.getHeaders("Origin"));if(!request.isSecure()||origins.size()>1||!origins.isEmpty()&&!origin.equals(origins.getFirst()))throw new NetworkInput.Problem(403,"ORIGIN_REJECTED");}
    private static <T>ResponseEntity<T> result(T value){return ResponseEntity.ok().header("Cache-Control","no-store").header("X-Content-Type-Options","nosniff").header("Referrer-Policy","no-referrer").body(value);}
    @GetMapping("/api/v1/public/network/stations") public ResponseEntity<NetworkCoverageReads.Stations> stations(HttpServletRequest request,HttpServletResponse response){boundary(request,response);var query=NetworkInput.query(request,Set.of("areaCode","serviceCode","after","limit"));var page=NetworkInput.cursor(query);String area=NetworkInput.code(query,"areaCode",false),service=NetworkInput.code(query,"serviceCode",false);return result(read.read(()->coverage.stations(area,service,page.after(),page.limit())));}
    @GetMapping("/api/v1/public/network/coverage") public ResponseEntity<Decision> coverage(HttpServletRequest request,HttpServletResponse response){boundary(request,response);var query=NetworkInput.query(request,Set.of("fromAreaCode","toAreaCode","serviceCode"));String from=NetworkInput.code(query,"fromAreaCode",true),to=NetworkInput.code(query,"toAreaCode",true),service=NetworkInput.code(query,"serviceCode",true);return result(read.readSnapshot(asOf->{
        var value=coverage.availability(from,to,service);if(!value.available())return new Decision(false,false,value.reasonCode(),value.datasetVersion(),value.serviceCode(),null,null,null,null);
        var tariff=tariffs.current(new NetworkTariffAvailability.Request(value.datasetVersion(),service,from,to,asOf));
        if(tariff==null||tariff.state()==NetworkTariffAvailability.State.UNAVAILABLE)throw new NetworkInput.Problem(503,"SOURCE_UNAVAILABLE");
        boolean eligible=tariff.state()==NetworkTariffAvailability.State.AVAILABLE;
        return new Decision(true,eligible,eligible?"AVAILABLE":"TARIFF_NOT_PUBLISHED",value.datasetVersion(),value.serviceCode(),value.originSiteId(),value.destinationSiteId(),value.linkId(),value.linkVersion());
    }));}
    @ExceptionHandler(Exception.class) public ResponseEntity<Map<String,String>> rejected(Exception error,HttpServletResponse response){var result=NetworkErrors.response(error,response);return ResponseEntity.status(result.getStatusCode()).headers(result.getHeaders()).header("X-Content-Type-Options","nosniff").header("Referrer-Policy","no-referrer").body(result.getBody());}
}
