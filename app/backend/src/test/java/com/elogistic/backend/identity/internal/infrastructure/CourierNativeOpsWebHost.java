package com.elogistic.backend.identity.internal.infrastructure;

import com.sun.net.httpserver.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

/** Owned Source/Test Web tier, like infra/local/nginx.conf: real static UI and
 * pass-through Ops requests to ONE actual packaged JAR. Never a business engine. */
final class CourierNativeOpsWebHost implements AutoCloseable {
    private static final Set<String> HOP=Set.of("host","connection","content-length","transfer-encoding","upgrade","expect","http2-settings","keep-alive","te","trailer");
    private final Instant deadline;private final Path assets;private final boolean handling,receiving;
    private final UUID deliveryWriteSite;
    private final UUID releaseAssignment;
    private final URI backend;private final HttpsServer server;private final ExecutorService executor=Executors.newFixedThreadPool(2);
    private final HttpClient client;private BooleanSupplier alive=()->false;private volatile boolean started,closed;
    CourierNativeOpsWebHost(CourierNativeHttpsPreparation prepared,Path web,Instant originalUntil)throws Exception{
        this(prepared,web,originalUntil,false);
    }
    CourierNativeOpsWebHost(CourierNativeHttpsPreparation prepared,Path web,Instant originalUntil,boolean handling)throws Exception{
        this(prepared,web,originalUntil,handling,false);
    }
    CourierNativeOpsWebHost(CourierNativeHttpsPreparation prepared,Path web,Instant originalUntil,boolean handling,boolean receiving)throws Exception{
        this(prepared, web, originalUntil, handling, receiving, null);
    }

    CourierNativeOpsWebHost(CourierNativeHttpsPreparation prepared, Path web, Instant originalUntil,
            boolean handling, boolean receiving, UUID assignmentCreateSite) throws Exception {
        this(prepared, web, originalUntil, handling, receiving, assignmentCreateSite, null);
    }

    CourierNativeOpsWebHost(CourierNativeHttpsPreparation prepared, Path web, Instant originalUntil,
            boolean handling, boolean receiving, UUID deliveryWriteSite, UUID releaseAssignment) throws Exception {
        this.deliveryWriteSite = deliveryWriteSite;
        this.releaseAssignment = releaseAssignment;
        this.handling=handling;this.receiving=receiving;Objects.requireNonNull(prepared);deadline=originalUntil.isBefore(prepared.certificate.getNotAfter().toInstant())?originalUntil:prepared.certificate.getNotAfter().toInstant();
        if(!Instant.now().isBefore(deadline))throw new IllegalArgumentException("ORIGINAL_WEB_DEADLINE_REQUIRED");assets=web.resolve("dist-customer").toRealPath();backend=prepared.origin;
        if(!"https".equals(backend.getScheme())||!"127.0.0.1".equals(backend.getHost())||backend.getPort()<1||backend.getUserInfo()!=null||backend.getQuery()!=null||backend.getFragment()!=null)throw new IllegalArgumentException("OWNED_MAIN_JAR_ORIGIN_REQUIRED");
        if(!Files.isRegularFile(assets.resolve("index.html")))throw new IllegalStateException("BUILT_OWNED_WEB_REQUIRED");
        client=HttpClient.newBuilder().sslContext(prepared.tls()).connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
        server=HttpsServer.create(new InetSocketAddress("127.0.0.1",0),0);server.setHttpsConfigurator(new HttpsConfigurator(prepared.serverTls()));server.setExecutor(executor);server.createContext("/",this::serve);
    }
    URI origin(){return URI.create("https://127.0.0.1:"+server.getAddress().getPort());}
    void start(BooleanSupplier alive){if(started||closed||!Instant.now().isBefore(deadline))throw new IllegalStateException("OWNED_WEB_SINGLE_START_REQUIRED");this.alive=Objects.requireNonNull(alive);started=true;server.start();}
    private boolean api(String method,String path){
        return "GET".equals(method)&&(path.startsWith("/api/v1/ops/")||Set.of("/api/v1/ops-auth/csrf","/api/v1/ops-auth/me").contains(path))
            ||"POST".equals(method)&&Set.of("/api/v1/ops-auth/login","/api/v1/ops-auth/refresh","/api/v1/ops-auth/logout").contains(path)
            ||handling&&"POST".equals(method)&&path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/linehaul-incidents/[0-9a-f-]{36}/handling/commands")
            ||receiving&&"POST".equals(method)&&path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/transfers/[0-9a-f-]{36}/receiving/(scans|reconciliations|confirmations)")
            || "POST".equals(method) && deliveryWritePath(path);
    }
    private boolean deliveryWritePath(String path) {
        if (deliveryWriteSite == null) return false;
        String assignment = "/api/v1/ops/sites/" + deliveryWriteSite + "/delivery-assignments";
        if (releaseAssignment == null) return path.equals(assignment);
        String release = assignment + "/" + releaseAssignment + "/release";
        return path.equals(release + "/scans") || path.equals(release + "/confirm");
    }

    private static void reply(HttpExchange x,int status,byte[] bytes)throws java.io.IOException{
        x.sendResponseHeaders(status,status==204||status==304?-1:bytes.length);if(status!=204&&status!=304)x.getResponseBody().write(bytes);
    }
    private void serve(HttpExchange x)throws java.io.IOException{
        try(x){
            x.getResponseHeaders().set("Cache-Control","no-store");x.getResponseHeaders().set("X-Content-Type-Options","nosniff");x.getResponseHeaders().set("Referrer-Policy","no-referrer");
            try{
                if(!started||closed||!alive.getAsBoolean()||!Instant.now().isBefore(deadline))throw new IllegalStateException("OWNED_WEB_CLOSED");
                String path=x.getRequestURI().getPath(),method=x.getRequestMethod();
                if(path.indexOf((char)92)>=0||Arrays.stream(path.split("/")).anyMatch(segment->segment.equals(".")||segment.equals(".."))){reply(x,404,new byte[0]);return;}
                if(api(method,path)){
                    byte[] body=x.getRequestBody().readNBytes(4097);if(body.length>4096){reply(x,413,new byte[0]);return;}
                    URI target=backend.resolve(x.getRequestURI().getRawPath()+(x.getRequestURI().getRawQuery()==null?"":"?"+x.getRequestURI().getRawQuery()));
                    if(!backend.getAuthority().equals(target.getAuthority()))throw new IllegalArgumentException("OWNED_API_TARGET_REQUIRED");
                    var request=HttpRequest.newBuilder(target).timeout(Duration.ofSeconds(10));
                    x.getRequestHeaders().forEach((name,values)->{if(!HOP.contains(name.toLowerCase(Locale.ROOT))&&!name.toLowerCase(Locale.ROOT).startsWith("x-forwarded-"))for(String value:values)request.header(name,value);});
                    var response=client.send(request.method(method,body.length==0?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofByteArray(body)).build(),HttpResponse.BodyHandlers.ofByteArray());
                    response.headers().map().forEach((name,values)->{if(!HOP.contains(name.toLowerCase(Locale.ROOT)))x.getResponseHeaders().put(name,new ArrayList<>(values));});
                    reply(x,response.statusCode(),response.body());return;
                }
                if(path.startsWith("/api/")||!"GET".equals(method)){reply(x,404,new byte[0]);return;}
                Path file;
                if(path.startsWith("/ops/")&&!path.contains("."))file=assets.resolve("index.html");
                else if(path.startsWith("/assets/")||path.equals("/media/argopost-logo-primary.png"))file=assets.resolve(path.substring(1)).normalize();
                else{reply(x,404,new byte[0]);return;}
                if(!file.startsWith(assets)||!Files.isRegularFile(file)||!file.toRealPath().startsWith(assets)){reply(x,404,new byte[0]);return;}
                String type=Files.probeContentType(file);if(file.toString().endsWith(".css"))type="text/css";else if(file.toString().endsWith(".js"))type="text/javascript";else if(file.toString().endsWith(".html"))type="text/html; charset=utf-8";else if(file.toString().endsWith(".png"))type="image/png";
                x.getResponseHeaders().set("Content-Type",type==null?"application/octet-stream":type);reply(x,200,Files.readAllBytes(file));
            }catch(InterruptedException e){Thread.currentThread().interrupt();reply(x,503,new byte[0]);}
            catch(Exception e){reply(x,503,"OWNED_WEB_UNAVAILABLE".getBytes(StandardCharsets.US_ASCII));}
        }
    }
    @Override public void close()throws Exception{
        if(closed)return;closed=true;server.stop(0);executor.shutdownNow();client.close();
        if(!executor.awaitTermination(5,TimeUnit.SECONDS))throw new IllegalStateException("OWNED_WEB_EXECUTOR_CLEANUP_REQUIRED");
    }
}
