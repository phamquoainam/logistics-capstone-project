package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.identity.api.StaffAdministration;
import com.elogistic.backend.identity.internal.application.port.FinanceChargeCapabilities;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Transport/DTO units only. Actual SYSTEM admission, SQL and consumer acceptance are separate. */
class ProductionFinanceCapabilitiesHttpTests {
    private static final UUID TARGET=UUID.randomUUID(),KEY=UUID.randomUUID(),CAP=UUID.randomUUID();
    private static final String BASE="/api/v1/admin/workforce/"+TARGET;
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final class Port implements FinanceChargeCapabilities {
        int receipts,writes;Revoke last;
        public Receipt grant(StaffAdministration.Context c,UUID key,Grant command){writes++;return new Receipt(key,TARGET,CAP,Operation.GRANT,4,1,"COMMITTED",false);}
        public Receipt revoke(StaffAdministration.Context c,UUID key,Revoke command){writes++;last=command;return new Receipt(key,TARGET,CAP,Operation.REVOKE,4,2,"COMMITTED",false);}
        public Page list(StaffAdministration.Context c,UUID target){return new Page(target,3,List.of());}
        public Receipt receipt(StaffAdministration.Context c,UUID target,UUID key){receipts++;return new Receipt(key,target,CAP,Operation.REVOKE,4,2,"COMMITTED",true);}
    }
    private static StaffAdministration authority(){return new StaffAdministration(){
        public <T>T execute(UUID request,UUID target,Function<Context,T> work){return work.apply(null);}
        public <T>T execute(UUID target,Function<Context,T> work){throw new AssertionError("REQUEST_BINDING_REQUIRED");}
        public void requireCurrent(Context context,Object resource){throw new AssertionError("UNIT_DOES_NOT_ISSUE_AUTHORITY");}
    };}
    private static MockHttpServletRequest request(String method,String path,String body){
        var request=new MockHttpServletRequest(method,path);request.setSecure(true);
        if(body!=null){request.setContentType("application/json");request.setContent(body.getBytes(StandardCharsets.UTF_8));}
        request.addHeader("Idempotency-Key",KEY.toString());return request;
    }
    @Test void receiptUsesUnambiguousSiblingRouteAndImmutableTargetVersion()throws Exception{
        var port=new Port();var http=new ProductionFinanceCapabilitiesHttp(authority(),port,()->true);
        var request=request("GET",BASE+"/finance-capability-commands/"+KEY,null);assertTrue(http.matches(request));
        var response=new MockHttpServletResponse();http.handle(request,response,UUID.randomUUID());
        assertEquals(200,response.getStatus());assertEquals("\"v4\"",response.getHeader("ETag"));assertEquals("no-store",response.getHeader("Cache-Control"));
        var body=JSON.readTree(response.getContentAsString());assertEquals(Set.of("operationId","targetId","capabilityId","operation","committedVersion","capabilityVersion","outcome","replayed"),body.propertyNames());
        assertEquals(KEY.toString(),body.get("operationId").asString());assertEquals(1,port.receipts);assertEquals(0,port.writes);
        var old=request("GET",BASE+"/finance-capabilities/commands/"+KEY,null);var denied=new MockHttpServletResponse();http.handle(old,denied,UUID.randomUUID());assertEquals(404,denied.getStatus());assertEquals(1,port.receipts);
    }
    @Test void revokeSeparatesTargetAndCapabilityVersionsAndRejectsMalformedCommandsBeforePort()throws Exception{
        var port=new Port();var http=new ProductionFinanceCapabilitiesHttp(authority(),port,()->true);String path=BASE+"/finance-capabilities/"+CAP+"/revoke";
        var absent=request("POST",path,"{\"expectedVersion\":1,\"reason\":\"Owned revoke\"}");var missing=new MockHttpServletResponse();http.handle(absent,missing,UUID.randomUUID());assertEquals(428,missing.getStatus());
        for(String body:List.of("{\"expectedVersion\":1,\"reason\":\"Owned revoke\",\"actorId\":\"forbidden\"}","{\"expectedVersion\":1,\"reason\":\"Owned revoke\"}{}","{\"expectedVersion\":1,\"reason\":\"Owned revoke\",\"reason\":\"duplicate\"}")){
            var malformed=request("POST",path,body);malformed.addHeader("If-Match","\"v3\"");var response=new MockHttpServletResponse();http.handle(malformed,response,UUID.randomUUID());assertEquals(400,response.getStatus());assertEquals(0,port.writes);
        }
        var good=request("POST",path,"{\"expectedVersion\":1,\"reason\":\"Owned revoke\"}");good.addHeader("If-Match","\"v3\"");var response=new MockHttpServletResponse();http.handle(good,response,UUID.randomUUID());
        assertEquals(200,response.getStatus());assertEquals(1,port.writes);assertEquals(3,port.last.expectedTargetVersion());assertEquals(1,port.last.expectedVersion());assertEquals(CAP,port.last.capabilityId());assertEquals(TARGET,port.last.accountId());
    }
}
