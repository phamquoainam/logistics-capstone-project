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
import java.util.regex.Pattern;

/** Owned Source/Test Web tier, like infra/local/nginx.conf: real static UI and
 * pass-through Ops requests to ONE actual packaged JAR. Never a business engine. */
final class CourierNativeOpsWebHost implements AutoCloseable {
    private static final Set<String> HOP=Set.of("host","connection","content-length","transfer-encoding","upgrade","expect","http2-settings","keep-alive","te","trailer");
    static final String EXPECTED_ENTRY_SHA256 = "test.reroute.ops-web-entry-sha256";
    private static final Pattern MODULE_ENTRY = Pattern.compile(
        "<script type=\"module\" crossorigin src=\"(/assets/index-[A-Za-z0-9_-]+\\.js)\"></script>");
    private final Instant deadline;private final Path assets;private final boolean handling,receiving;
    private final Map<Path, String> boundBundle;
    private final Set<String> stationWritePaths;
    private final PickupNativeHttpsRuntime.WebSteps pickup;
    private final URI backend;private final HttpsServer server;
    // Idle browser TLS preconnects must not occupy every worker in this loopback-only test host.
    private final ExecutorService executor=Executors.newVirtualThreadPerTaskExecutor();
    private final HttpClient client;private BooleanSupplier alive=()->false;private volatile boolean started,closed;
    CourierNativeOpsWebHost(CourierNativeHttpsPreparation prepared,Path web,Instant originalUntil)throws Exception{
        this(prepared,web,originalUntil,false);
    }
    CourierNativeOpsWebHost(CourierNativeHttpsPreparation prepared,Path web,Instant originalUntil,boolean handling)throws Exception{
        this(prepared,web,originalUntil,handling,false);
    }
    CourierNativeOpsWebHost(CourierNativeHttpsPreparation prepared,Path web,Instant originalUntil,boolean handling,boolean receiving)throws Exception{
        this(prepared,web,originalUntil,handling,receiving,Set.of());
    }
    CourierNativeOpsWebHost(CourierNativeHttpsPreparation prepared,Path web,Instant originalUntil,boolean handling,
            boolean receiving,UUID assignmentSite)throws Exception{
        this(prepared,web,originalUntil,handling,receiving,assignmentSite==null?Set.of():
            Set.of("/api/v1/ops/sites/"+assignmentSite+"/delivery-assignments"));
    }
    static CourierNativeOpsWebHost createTrip(CourierNativeHttpsPreparation prepared, Path web, Instant originalUntil,
            UUID hub) throws Exception {
        return new CourierNativeOpsWebHost(prepared, web, originalUntil, false, false,
            Set.of("/api/v1/ops/sites/" + Objects.requireNonNull(hub) + "/transfers"));
    }
    static CourierNativeOpsWebHost stationRelease(CourierNativeHttpsPreparation prepared,Path web,Instant originalUntil,
            UUID site,UUID assignment)throws Exception{
        String path="/api/v1/ops/sites/"+Objects.requireNonNull(site)+"/delivery-assignments/"+Objects.requireNonNull(assignment)+"/release";
        return new CourierNativeOpsWebHost(prepared,web,originalUntil,false,false,Set.of(path+"/scans",path+"/confirm"));
    }
    private CourierNativeOpsWebHost(CourierNativeHttpsPreparation prepared,Path web,Instant originalUntil,boolean handling,
            boolean receiving,Set<String> stationWritePaths)throws Exception{
        this(prepared,web,originalUntil,handling,receiving,stationWritePaths,null);
    }
    static CourierNativeOpsWebHost pickup(CourierNativeHttpsPreparation prepared, Path web, Instant until,
                                         PickupNativeHttpsRuntime.WebSteps steps) throws Exception {
        return new CourierNativeOpsWebHost(prepared, web, until, false, false, Set.of(), Objects.requireNonNull(steps));
    }
    private CourierNativeOpsWebHost(CourierNativeHttpsPreparation prepared,Path web,Instant originalUntil,boolean handling,
            boolean receiving,Set<String> stationWritePaths, PickupNativeHttpsRuntime.WebSteps pickup)throws Exception{
        this.pickup=pickup;
        this.stationWritePaths=stationWritePaths;
        this.handling=handling;this.receiving=receiving;Objects.requireNonNull(prepared);deadline=originalUntil.isBefore(prepared.certificate.getNotAfter().toInstant())?originalUntil:prepared.certificate.getNotAfter().toInstant();
        if(!Instant.now().isBefore(deadline))throw new IllegalArgumentException("ORIGINAL_WEB_DEADLINE_REQUIRED");assets=web.resolve("dist-customer").toRealPath();backend=prepared.origin;
        if(!"https".equals(backend.getScheme())||!"127.0.0.1".equals(backend.getHost())||backend.getPort()<1||backend.getUserInfo()!=null||backend.getQuery()!=null||backend.getFragment()!=null)throw new IllegalArgumentException("OWNED_MAIN_JAR_ORIGIN_REQUIRED");
        if(!Files.isRegularFile(assets.resolve("index.html")))throw new IllegalStateException("BUILT_OWNED_WEB_REQUIRED");
        boundBundle = verifyExpectedEntry(web);
        client=HttpClient.newBuilder().sslContext(prepared.tls()).connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
        server=HttpsServer.create(new InetSocketAddress("127.0.0.1",0),0);server.setHttpsConfigurator(new HttpsConfigurator(prepared.serverTls()));server.setExecutor(executor);server.createContext("/",this::serve);
    }
    static Map<Path, String> verifyExpectedEntry(Path web) throws Exception {
        String expected = System.getProperty(EXPECTED_ENTRY_SHA256);
        if (expected == null) return Map.of();
        if (!expected.matches("[a-f0-9]{64}")) {
            throw new IllegalArgumentException("OWNED_WEB_ENTRY_SHA256_REQUIRED");
        }
        Path assets = web.resolve("dist-customer").toRealPath();
        Path index = assets.resolve("index.html");
        if (!Files.isRegularFile(index) || !index.toRealPath().startsWith(assets)) {
            throw new IllegalStateException("OWNED_WEB_INDEX_REQUIRED");
        }
        byte[] html = Files.readAllBytes(index);
        var module = MODULE_ENTRY.matcher(new String(html, StandardCharsets.UTF_8));
        if (!module.find()) throw new IllegalStateException("OWNED_WEB_MODULE_ENTRY_REQUIRED");
        Path entry = assets.resolve(module.group(1).substring(1));
        if (module.find()) throw new IllegalStateException("OWNED_WEB_MODULE_ENTRY_AMBIGUOUS");
        if (!Files.isRegularFile(entry) || !entry.toRealPath().startsWith(assets)
                || !expected.equals(CourierNativeHttpsPreparation.sha(Files.readAllBytes(entry)))) {
            throw new IllegalStateException("OWNED_WEB_ENTRY_SHA256_MISMATCH");
        }
        return Map.of(index, CourierNativeHttpsPreparation.sha(html), entry, expected);
    }
    URI origin(){return URI.create("https://127.0.0.1:"+server.getAddress().getPort());}
    void start(BooleanSupplier alive){if(started||closed||!Instant.now().isBefore(deadline))throw new IllegalStateException("OWNED_WEB_SINGLE_START_REQUIRED");this.alive=Objects.requireNonNull(alive);started=true;server.start();}
    private boolean api(String method,String path){
        return "GET".equals(method)&&(path.startsWith("/api/v1/ops/")||Set.of("/api/v1/ops-auth/csrf","/api/v1/ops-auth/me").contains(path))
            ||"POST".equals(method)&&Set.of("/api/v1/ops-auth/login","/api/v1/ops-auth/refresh","/api/v1/ops-auth/logout").contains(path)
            ||handling&&"POST".equals(method)&&path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/linehaul-incidents/[0-9a-f-]{36}/handling/commands")
            ||receiving&&"POST".equals(method)&&path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/transfers/[0-9a-f-]{36}/receiving/(scans|reconciliations|confirmations)")
            ||"POST".equals(method)&&stationWritePaths.contains(path);
    }
    private static void reply(HttpExchange x,int status,byte[] bytes)throws java.io.IOException{
        x.sendResponseHeaders(status,status==204||status==304?-1:bytes.length);if(status!=204&&status!=304)x.getResponseBody().write(bytes);
    }
    // Match the opt-in Playwright timing groups. Never emit raw paths, query strings or headers.
    static String timingGroup(String method, String path) {
        if (!"GET".equals(method)) return null;
        if ("/api/v1/ops/sites".equals(path)) return "SITES";
        if (!path.matches("/api/v1/ops/sites/[0-9a-f-]{36}/[^/]+")) return null;
        return switch (path.substring(path.lastIndexOf('/') + 1)) {
            case "delivery-assignments" -> "ASSIGNMENTS";
            case "delivery-eligibility" -> "ELIGIBILITY";
            case "delivery-assignment-candidates" -> "CANDIDATES";
            default -> null;
        };
    }

    private HttpResponse<byte[]> relay(HttpRequest request) throws java.io.IOException, InterruptedException {
        String group = "1".equals(System.getenv("S003_TEST_ASSIGNMENT_TIMING"))
            ? timingGroup(request.method(), request.uri().getPath()) : null;
        long start = System.nanoTime();
        int status = 0;
        String result = "RELAY_FAILED";
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            status = response.statusCode();
            result = "UPSTREAM";
            return response;
        } catch (HttpTimeoutException timeout) {
            result = "RELAY_TIMEOUT";
            throw timeout;
        } finally {
            if (group != null) {
                System.out.printf("OPS_TEST_GET %s %s status=%d elapsedMs=%d%n", group, result, status,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
            }
        }
    }

    private void serve(HttpExchange x)throws java.io.IOException{
        try(x){
            x.getResponseHeaders().set("Cache-Control","no-store");x.getResponseHeaders().set("X-Content-Type-Options","nosniff");x.getResponseHeaders().set("Referrer-Policy","no-referrer");
            try{
                if(!started||closed||!alive.getAsBoolean()||!Instant.now().isBefore(deadline))throw new IllegalStateException("OWNED_WEB_CLOSED");
                String path=x.getRequestURI().getPath(),method=x.getRequestMethod();
                if(path.indexOf((char)92)>=0||Arrays.stream(path.split("/")).anyMatch(segment->segment.equals(".")||segment.equals(".."))){reply(x,404,new byte[0]);return;}
                boolean pickupPost = pickup != null && "POST".equals(method) && pickup.permits(x.getRequestURI());
                if(api(method,path) || pickupPost){
                    byte[] body=x.getRequestBody().readNBytes(4097);if(body.length>4096){reply(x,413,new byte[0]);return;}
                    URI target=backend.resolve(x.getRequestURI().getRawPath()+(x.getRequestURI().getRawQuery()==null?"":"?"+x.getRequestURI().getRawQuery()));
                    if(!backend.getAuthority().equals(target.getAuthority()))throw new IllegalArgumentException("OWNED_API_TARGET_REQUIRED");
                    var request=HttpRequest.newBuilder(target).timeout(Duration.ofSeconds(10));
                    x.getRequestHeaders().forEach((name,values)->{if(!HOP.contains(name.toLowerCase(Locale.ROOT))&&!name.toLowerCase(Locale.ROOT).startsWith("x-forwarded-"))for(String value:values)request.header(name,value);});
                    if (pickupPost && (!pickup.matches(x.getRequestURI(), x.getRequestHeaders().get("If-Match"), body)
                            || closed || !alive.getAsBoolean()
                            || !Instant.now().isBefore(deadline))) { reply(x, 404, new byte[0]); return; }
                    var response=relay(request.method(method,body.length==0?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofByteArray(body)).build());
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
                byte[] bytes = Files.readAllBytes(file);
                String expected = boundBundle.get(file);
                if (expected != null && !expected.equals(CourierNativeHttpsPreparation.sha(bytes))) {
                    throw new IllegalStateException("OWNED_WEB_BUNDLE_CHANGED");
                }
                x.getResponseHeaders().set("Content-Type",type==null?"application/octet-stream":type);reply(x,200,bytes);
            }catch(InterruptedException e){Thread.currentThread().interrupt();reply(x,503,new byte[0]);}
            catch(Exception e){reply(x,503,"OWNED_WEB_UNAVAILABLE".getBytes(StandardCharsets.US_ASCII));}
        }
    }
    @Override public void close()throws Exception{
        if(closed)return;closed=true;server.stop(0);executor.shutdownNow();client.close();
        if(!executor.awaitTermination(5,TimeUnit.SECONDS))throw new IllegalStateException("OWNED_WEB_EXECUTOR_CLEANUP_REQUIRED");
    }
}
