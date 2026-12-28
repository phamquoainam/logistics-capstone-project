package com.elogistic.backend.identity.internal.infrastructure;

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarFile;
import javax.net.ssl.SSLContext;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Owned acceptance process: the real packaged application, never the test classpath.
 * No shared target, extra container, source mutation or authority is introduced. */
final class CourierCompletionFullBackendProcess implements AutoCloseable {
    private final Process child;
    private final Path settings,diagnostic;
    private final Set<String> protectedValues;
    private CourierCompletionFullBackendProcess(Process child,Path settings,Path diagnostic,Set<String> secrets){
        this.child=child;this.settings=settings;this.diagnostic=diagnostic;this.protectedValues=secrets;
    }
    static CourierCompletionFullBackendProcess start(Map<String,Object> configured,Path directory,SSLContext tls,String origin)throws Exception{
        Path jar=Path.of(Objects.requireNonNull(System.getProperty("test.pod.full-application-jar"),"QUALIFIED_MAIN_JAR_REQUIRED")).toRealPath();
        Path classes=Path.of("target/classes").toRealPath();
        try(var archive=new JarFile(jar.toFile());var files=Files.walk(classes)){
            assertEquals("com.elogistic.backend.BackendApplication",archive.getManifest().getMainAttributes().getValue("Start-Class"));
            assertEquals("org.springframework.boot.loader.launch.JarLauncher",archive.getManifest().getMainAttributes().getValue("Main-Class"));
            var expected=new HashSet<String>();
            for(Path file:files.filter(Files::isRegularFile).toList()){
                String name="BOOT-INF/classes/"+classes.relativize(file).toString().replace(File.separatorChar,'/');expected.add(name);
                var entry=archive.getJarEntry(name);assertNotNull(entry,"JAR_MUST_MATCH_CURRENT_MAIN_CLASSES_AND_RESOURCES");
                try(var in=archive.getInputStream(entry)){assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)),MessageDigest.getInstance("SHA-256").digest(in.readAllBytes()),"JAR_MAIN_BYTE_MISMATCH");}
            }
            var actual=new HashSet<String>();
            for(var entry:Collections.list(archive.entries())){
                assertFalse(entry.getName().contains("test-classes")||entry.getName().contains("/testsupport/"),"NO_TEST_CLASSES_IN_APPLICATION_JAR");
                if(entry.getName().startsWith("BOOT-INF/classes/")&&!entry.isDirectory())actual.add(entry.getName());
            }
            assertEquals(expected,actual,"NO_EXTRA_MAIN_CLASSES_OR_REPLACEMENT_RESOURCES");
        }
        var properties=new Properties();configured.forEach((key,value)->properties.setProperty(key,String.valueOf(value)));
        // The real artifact creates its own production DataSource and typed ports.
        String excluded=properties.getProperty("spring.autoconfigure.exclude");
        properties.setProperty("spring.autoconfigure.exclude",String.join(",",Arrays.stream(excluded.split(",")).filter(v->!v.equals("org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration")).toList()));
        properties.setProperty("spring.profiles.active","identity,postgres,customer");
        properties.setProperty("spring.datasource.url",properties.getProperty("PG_DB_URL"));
        properties.setProperty("spring.datasource.username",properties.getProperty("PG_RUNTIME_USER"));
        properties.setProperty("spring.datasource.password",properties.getProperty("PG_RUNTIME_PASSWORD"));
        properties.setProperty("spring.datasource.hikari.maximum-pool-size","4");
        properties.setProperty("spring.datasource.hikari.minimum-idle","0");
        Path settings=directory.resolve("full-backend-settings-private.properties"),log=directory.resolve("full-backend-private.log"),tmp=Files.createDirectory(directory.resolve("full-backend-tmp"));
        var secrets=new HashSet<String>();
        for(String key:properties.stringPropertyNames()){
            String value=properties.getProperty(key);String label=key.toLowerCase(Locale.ROOT);
            if(value.length()>=24&&(label.contains("password")||label.contains("key")||label.contains("hmac")))secrets.add(value);
            if(label.contains("keys")&&!label.contains("jwk")){
                var node=JsonMapper.builder().build().readTree(value);
                if(node!=null&&node.isObject())for(var entry:node.properties())if(entry.getValue().isString()&&entry.getValue().asString().length()>=24)secrets.add(entry.getValue().asString());
            }
            if(label.contains("jwk")){
                var json=JsonMapper.builder().build().readTree(value);
                for(var item:json.get("keys"))for(String part:List.of("d","p","q","dp","dq","qi"))if(item.get(part)!=null)secrets.add(item.get(part).asString());
            }
        }
        try(var out=Files.newOutputStream(settings,StandardOpenOption.CREATE_NEW)){properties.store(out,null);}
        if(Files.getFileStore(settings).supportsFileAttributeView("posix"))Files.setPosixFilePermissions(settings,java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
        var command=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString(),"-Xms64m","-Xmx384m","-Djava.io.tmpdir="+tmp,"-jar",jar.toString(),"--spring.config.additional-location="+settings.toUri());
        // BL-501 starts a fresh application per Web assignment and release alongside the emulator.
        if ("BL501_THREE".equals(System.getProperty("test.bl501.device"))) {
            command.command().addAll(1, List.of("-XX:TieredStopAtLevel=1", "-XX:ActiveProcessorCount=2"));
        }
        var inherited=new HashMap<>(command.environment());command.environment().clear();for(String key:List.of("SystemRoot","WINDIR","PATH"))if(inherited.containsKey(key))command.environment().put(key,inherited.get(key));
        command.directory(directory.toFile()).redirectErrorStream(true).redirectOutput(log.toFile());
        CourierCompletionFullBackendProcess owned=null;
        try{
            owned=new CourierCompletionFullBackendProcess(command.start(),settings,log,secrets);
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(90);
            try(var client=HttpClient.newBuilder().sslContext(tls).connectTimeout(Duration.ofSeconds(2)).followRedirects(HttpClient.Redirect.NEVER).build()){
                while(true){
                    if(!owned.child.isAlive())throw new IllegalStateException("FULL_BACKEND_PROCESS_EXITED_BEFORE_NATIVE_READINESS");
                    try{
                        var result=client.send(HttpRequest.newBuilder(URI.create(origin+"/api/v1/courier-auth/me")).timeout(Duration.ofSeconds(3)).GET().build(),HttpResponse.BodyHandlers.discarding());
                        if(result.statusCode()==401&&result.headers().firstValue("Cache-Control").orElse("").equals("no-store"))break;
                    }catch(IOException unavailable){/* Same live process, bounded readiness; no restart. */}
                    assertTrue(System.nanoTime()<deadline,"FULL_BACKEND_NATIVE_READINESS_DEADLINE");Thread.sleep(100);
                }
            }
            System.out.println("FULL_BACKEND_PROCESS_TLS_NATIVE_401_READY_MAIN_JAR_ONLY");return owned;
        }catch(Exception|AssertionError failure){if(owned!=null){try{owned.close();}catch(Exception|AssertionError cleanup){failure.addSuppressed(cleanup);}}else Files.deleteIfExists(settings);throw failure;}
    }
    boolean isAlive(){return child.isAlive();}
    @Override public void close()throws Exception{
        try{
            if(child.isAlive()){child.destroy();if(!child.waitFor(10,TimeUnit.SECONDS)){child.destroyForcibly();assertTrue(child.waitFor(10,TimeUnit.SECONDS),"OWNED_FULL_BACKEND_PROCESS_CLEANUP_REQUIRED");}}
            assertFalse(child.isAlive());
            Path root=Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY")));
            for(String name:List.of("task-c-secrets.txt","native-http-secrets.txt")){
                Path registry=root.resolve(name);if(Files.exists(registry)){assertFalse(Files.isSymbolicLink(registry));assertTrue(Files.size(registry)<=65536);protectedValues.addAll(Files.readAllLines(registry));}
            }
            assertTrue(Files.size(diagnostic)<=16*1024*1024,"FULL_BACKEND_DIAGNOSTIC_MUST_BE_BOUNDED");String text=Files.readString(diagnostic);
            for(String value:protectedValues)if(value.length()>=24)assertFalse(text.contains(value),"FULL_BACKEND_CREDENTIAL_IN_PRIVATE_DIAGNOSTIC");
            assertFalse(text.contains("BEGIN PRIVATE KEY")||text.contains("BEGIN RSA PRIVATE KEY"),"PRIVATE_KEY_IN_BACKEND_DIAGNOSTIC");
            System.out.println("FULL_BACKEND_PROCESS_CLEANUP_AND_PRIVATE_CREDENTIAL_AUDIT_PASS");
        }finally{Files.deleteIfExists(settings);protectedValues.clear();}
    }
}
