package com.elogistic.backend.identity.internal.infrastructure;

import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Serve the already built Web client on the owned TLS origin. Neither Web role is automated. */
final class NativeCounterWeb {
    private static final JsonMapper JSON=JsonMapper.builder().build();

    static Path validated(String variable) throws Exception {
        var path=Path.of(Objects.requireNonNull(System.getenv(variable))).toRealPath();
        if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS))throw NativeCodRemittance.denied();
        var expected=System.getenv(variable+"_SHA256");
        if(!HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)))
                .equalsIgnoreCase(expected))throw NativeCodRemittance.denied();
        return path;
    }

    static Path bind(Path root,UUID station,String name)throws Exception {
        return bind(root,station,name,null);
    }

    /** Display context only. Neither a static asset nor these references grant access. */
    static Path bind(Path root,UUID station,String name,UUID organization)throws Exception {
        requireDisplay(station,name,organization);
        var input=validated("E_COUNTER_INDEX").getParent();
        var web=Files.createDirectory(root.resolve("counter-web"));
        int replacements=0,organizationBindings=0;
        var digest=MessageDigest.getInstance("SHA-256");
        try(var paths=Files.walk(input)){
            for(Path entry:paths.sorted().toList()){
                if(Files.isSymbolicLink(entry))throw NativeCodRemittance.denied();
                if(Files.isDirectory(entry,LinkOption.NOFOLLOW_LINKS))continue;
                if(!Files.isRegularFile(entry,LinkOption.NOFOLLOW_LINKS))throw NativeCodRemittance.denied();
                var relative=input.relativize(entry);
                var key=relative.toString().replace('\\','/');
                if(key.equals(".gitkeep"))continue;
                if(!key.matches("index[.]html|(?:assets|media)/[a-zA-Z0-9_.-]+[.](?:js|css|png|svg)"
                        +"|media/argo/(?:[a-zA-Z0-9_-]+[.](?:woff2|svg|png)|OFL[.]txt)|assets/merchant-cod[.]html"))
                    throw NativeCodRemittance.denied();
                var out=web.resolve(relative);
                Files.createDirectories(out.getParent());
                var content=Files.readAllBytes(entry);
                digest.update(key.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                digest.update(MessageDigest.getInstance("SHA-256").digest(content));
                if(key.endsWith(".js")){
                    var js=new String(content,java.nio.charset.StandardCharsets.UTF_8);
                    if(js.contains("UNBOUND_FINAL_STATION")){
                        if(!js.contains("UNBOUND_STATION_NAME"))throw NativeCodRemittance.denied();
                        replacements++;
                    }
                    if(js.contains("UNBOUND_FINANCE_ORGANIZATION"))organizationBindings++;
                    content=bindDisplay(js,station,name,organization).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                }
                Files.write(out,content,StandardOpenOption.CREATE_NEW);
            }
        }
        if(replacements!=1 || organizationBindings!=(organization==null?0:1)
                || !HexFormat.of().formatHex(digest.digest())
                .equalsIgnoreCase(System.getenv("E_COUNTER_ASSETS_SHA256")))throw NativeCodRemittance.denied();
        return web;
    }

    private static void requireDisplay(UUID station,String name,UUID organization) {
        if(station==null || station.equals(new UUID(0,0)) || name==null || name.isBlank() || name.length()>100
                || name.chars().anyMatch(Character::isISOControl)
                || organization!=null && (organization.equals(new UUID(0,0)) || organization.equals(station)))
            throw NativeCodRemittance.denied();
    }

    static String bindDisplay(String js,UUID station,String name,UUID organization)throws Exception {
        requireDisplay(station,name,organization);
        if(js.contains("UNBOUND_FINANCE_ORGANIZATION") && organization==null)throw NativeCodRemittance.denied();
        var bound=js.replace("`UNBOUND_FINAL_STATION`",JSON.writeValueAsString(station.toString()))
                .replace("`UNBOUND_STATION_NAME`",JSON.writeValueAsString(name));
        if(organization!=null)bound=bound.replace("`UNBOUND_FINANCE_ORGANIZATION`",
                JSON.writeValueAsString(organization.toString()));
        if(bound.contains("UNBOUND_"))throw NativeCodRemittance.denied();
        return bound;
    }

    static void serve(Map<String,Object> properties,Path web){
        properties.put("spring.web.resources.static-locations",web.toUri().toString());
        properties.put("spring.web.resources.cache.cachecontrol.no-store",true);
        properties.put("spring.web.resources.chain.cache",false);
    }

    static void observe(AdminOnboardingPostgresFixture fixture,DataSource source,IsolatedCashierShiftPeople people,
            CourierNativeHttpsPreparation prepared,UUID site,CourierNativeHttpsHost.Credentials manager,
            CourierNativeHttpsHost.Credentials clerk,CourierNativeHttpsHost.Credentials mobile,
            Instant end,UUID organization,BooleanSupplier proof)throws Exception {
        prepared.requireCurrent();
        String name=new JdbcTemplate(source).queryForObject("""
                SELECT v.name FROM dispatch.carrier_site s JOIN dispatch.carrier_site_version v ON s.id=v.site_id
                WHERE s.id=? AND s.type='STATION' AND v.state='ACTIVE' AND v.environment='TEST'
                AND v.effective_from<=clock_timestamp() AND v.effective_to IS NULL
                AND 'SITE_READ'=ANY(v.capabilities) AND 'LINEHAUL_RECEIVING'=ANY(v.capabilities)
                """,String.class,site);
        var web=bind(prepared.directory,site,name,organization);
        try(var inbox=new CustomerSmtpTestInbox(1,false,false,250,null,120000)){
            var settings=FinanceHttpsRuntime.settings(fixture,prepared.directory,prepared.password,
                    prepared.origin.getPort(),prepared.origin.toString(),inbox);
            serve(settings,web);
            prepared.requireCurrent();
            try(var host=FinanceHttpsRuntime.counterHost(source,people,settings)){
                prepared.requireCurrent();
                var data=new LinkedHashMap<String,Object>();
                data.put("origin",prepared.origin.toString());
                data.put("certificate",prepared.directory.resolve("server-cert.pem").toString());
                data.put("limit",end.toString());
                data.put("site",site.toString());
                Runnable guard=()->{
                    prepared.requireCurrent();
                    if(!host.isActive() || !Instant.now().isBefore(end))throw NativeCodRemittance.denied();
                };
                // V91.1 invalidates both session and refresh on site changes. No session transfer.
                // Only refill the empty login form. The operator submits and handles all money actions.
                guard.run();
                var entry=validated("E_COUNTER_LOGIN");
                if(!entry.equals(prepared.directory.getParent().resolve("counter_login.py")))
                    throw NativeCodRemittance.denied();
                System.out.println("TEST_E_FIN03_OPEN_COURIER_LOGIN_FORM");
                runOperator(new ProcessBuilder(System.getenv("CUR06_NATIVE_PYTHON"),"-B",entry.toString()),
                        Map.of("login",mobile.login(),"password",mobile.password(),"limit",end.toString(),
                               "origin",prepared.origin.toString()), guard,"LOGIN_FORM_FILLED");
                System.out.println("TEST_E_FIN03_LOGIN_MANUALLY_THEN_ASSIGN");
                data.put("ops",List.of(manager.login(),manager.password()));
                data.put("clerk",List.of(clerk.login(),clerk.password()));
                browser(data,guard);
                prepared.requireCurrent();
                if(!proof.getAsBoolean())throw NativeCodRemittance.denied();
            }
        }
    }

    static void browser(Map<String,Object> data,Runnable guard)throws Exception {
        runOperator(new ProcessBuilder("node",validated("E_COUNTER_OPERATOR").toString()),
                data,guard,data.containsKey("ops")?"CLOSED_VISIBLE":"BOTH_LOGIN_FORMS");
    }

    static void runOperator(ProcessBuilder command,Map<String,Object> data,Runnable guard,
                                    String expected)throws Exception {
        guard.run();
        var child=command.redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try{
            try(var writer=child.outputWriter(java.nio.charset.StandardCharsets.UTF_8)){
                guard.run();
                writer.write(JSON.writeValueAsString(data));
            }
            while(!child.waitFor(150,TimeUnit.MILLISECONDS))guard.run();
            guard.run();
            String result=new String(child.getInputStream().readNBytes(80),java.nio.charset.StandardCharsets.US_ASCII).trim();
            if(child.exitValue()!=0 || !result.equals(expected))
                throw new IllegalStateException("E_COUNTER_OPERATOR_FAILED_"+expected);
        }finally{
            if(child.isAlive()){
                child.descendants().forEach(ProcessHandle::destroyForcibly);
                child.destroyForcibly();
                child.waitFor(4,TimeUnit.SECONDS);
            }
        }
    }
}
