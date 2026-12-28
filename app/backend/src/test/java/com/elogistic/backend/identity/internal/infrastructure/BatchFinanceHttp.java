package com.elogistic.backend.identity.internal.infrastructure;

import java.time.Instant;
import java.util.*;
import javax.net.ssl.SSLContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Each Finance user keeps its own HTTPS session and CSRF cookies. No automatic repeat of a command. */
final class BatchFinanceHttp implements AutoCloseable {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final UUID org;
    private final Instant until;
    private final String origin;
    private final SSLContext tls;
    private final Map<String,WorkforceHttpsRuntime.Client> sessions=new LinkedHashMap<>();
    private final Map<String,String> access=new HashMap<>();

    BatchFinanceHttp(UUID org, Instant until, String origin, SSLContext tls){
        this.org=org;
        this.until=until;
        this.origin=origin;
        this.tls=tls;
    }

    void login(String role, UUID id, CourierNativeHttpsHost.Credentials login) throws Exception {
        if(!Instant.now().isBefore(until) || sessions.containsKey(role) || sessions.size()>=6)throw new SecurityException();
        var client=new WorkforceHttpsRuntime.Client(origin,tls,true);
        sessions.put(role,client);
        access.put(role,FinanceHttpsRuntime.login(client,login.login(),login.password(),id));
    }

    JsonNode post(String role,String path,Map<String,Object> body,UUID key,int expected) throws Exception {
        if(!path.matches("(reconciliation|settlements|freight)/[a-z0-9/-]+") || !access.containsKey(role)
                || !Instant.now().isBefore(until))throw new SecurityException();
        var client=sessions.get(role);
        var headers=new HashMap<String,String>();
        headers.put("X-CSRF-Token",FinanceHttpsRuntime.csrf(client));
        if(key!=null)headers.put("Idempotency-Key",key.toString());
        String endpoint="/api/v1/finance-operations/"+(path.startsWith("freight/")?"":"organizations/"+org+"/")+path;
        if(!Instant.now().isBefore(until))throw new SecurityException();
        var result=client.call("POST",endpoint,body,access.get(role),true,headers);
        if(result.statusCode()!=expected || !"no-store".equals(result.headers().firstValue("Cache-Control").orElse("")))
            throw new IllegalStateException("FINANCE_"+role+"_"+path.substring(path.lastIndexOf('/')+1)+"_HTTP_"+result.statusCode());
        return JSON.readTree(result.body());
    }

    @Override public void close() throws Exception {
        Exception first=null;
        for(var entry:sessions.entrySet()){
            try(var client=entry.getValue()){
                boolean issued=access.containsKey(entry.getKey()) || client.cookies.getCookieStore().getCookies().stream()
                        .anyMatch(c->c.getName().equals("__Host-argopost.finance.refresh"));
                if(issued && client.call("POST","/api/v1/finance-auth/logout",null,
                        null,true,Map.of("X-CSRF-Token",FinanceHttpsRuntime.csrf(client))).statusCode()!=204)
                    throw new IllegalStateException("FINANCE_LOGOUT_REQUIRED");
            }catch(Exception error){
                if(first==null)first=error;
                else first.addSuppressed(error);
            }
        }
        sessions.clear();
        access.clear();
        if(first!=null)throw first;
    }
}
