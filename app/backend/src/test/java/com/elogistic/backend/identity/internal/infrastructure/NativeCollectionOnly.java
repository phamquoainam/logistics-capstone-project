package com.elogistic.backend.identity.internal.infrastructure;

import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import tools.jackson.databind.json.JsonMapper;

/** Isolated E observer only. Real actor actions stay in the app. Never reissue a collection. */
final class NativeCollectionOnly implements NativeCodCohortProof.CollectionDevice {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private boolean used;
    private NativeCounterDesk desk;
    synchronized void bind(NativeCounterDesk value) {
        if(used || desk!=null)throw NativeCodRemittance.denied();
        desk=Objects.requireNonNull(value);
    }
    synchronized void afterHost(NativeCodCohortProof.Original cod,NativeCodCohortProof.Receipt receipt,
                                Map<String,String> baseline)throws Exception {
        if(!used || desk==null)throw NativeCodRemittance.denied();
        desk.complete(cod,receipt,baseline);
    }

    @Override public synchronized void collect(CourierNativeHttpsHost host, NativeCodCohortProof.Pair pair,
            Supplier<NativeCodCohortProof.CollectionReference> readReceipt) throws Exception {
        host.requireCurrent();
        if(used) throw new IllegalStateException("E_NO_SECOND_COLLECTION");
        used=true;
        if(!host.reference().assignmentId().toString().equals(pair.assignmentId())
                || !host.labels().stream().map(x->x.parcelId().toString()).toList().equals(pair.parcelIds()))
            throw new IllegalStateException("E_RELEASE_DRIFT");
        var root=Path.of(System.getenv("TASK_C_PRIVATE_DIRECTORY")).toRealPath();
        var controller=Path.of(System.getenv("CUR06_NATIVE_CONTROLLER")).toRealPath().resolveSibling("collection_entry.py");
        var input=JSON.writeValueAsString(Map.of("pair",pair,"reference",host.reference(),
                "descriptorPath",host.publicDescriptor().toString(),"source",CourierNativeHttpsPreparation.sourceSha(),
                "helper",CourierNativeHttpsPreparation.helperHash()));
        host.requireCurrent();
        Files.createFile(root.resolve("collection-observer-started"));
        observe(host,controller,input,readReceipt);
    }

    static void collectBatch(CourierNativeHttpsHost host,int index,
            com.elogistic.backend.dispatch.api.StationDeliveryRelease.Reference reference,
            NativeCodCohortProof.Pair pair,Supplier<NativeCodCohortProof.CollectionReference> receipt)throws Exception {
        host.requireCurrent();
        if(index<0 || index>=3 || !reference.assignmentId().toString().equals(pair.assignmentId()))
            throw new IllegalStateException("BL501_PAIR_REQUIRED");
        var controller=NativeCounterWeb.validated("BL501_COLLECTION_ENTRY");
        var root=Path.of(System.getenv("TASK_C_PRIVATE_DIRECTORY")).toRealPath();
        Files.createFile(root.resolve("bl501-observer-"+index+".started"));
        var input=JSON.writeValueAsString(Map.of("pair",pair,"reference",reference,"index",index,
                "login",host.credentials().login(),"password",host.credentials().password(),
                "descriptorPath",host.publicDescriptor().toString(),"source",CourierNativeHttpsPreparation.sourceSha(),
                "helper",CourierNativeHttpsPreparation.helperHash()));
        observe(host,controller,input,receipt);
    }

    private static void observe(CourierNativeHttpsHost host,Path controller,String input,
            Supplier<NativeCodCohortProof.CollectionReference> readReceipt)throws Exception {
        host.requireCurrent();
        Process process=new ProcessBuilder(System.getenv("CUR06_NATIVE_PYTHON"),"-B",controller.toString())
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            exchange(process,input,host::requireCurrent,readReceipt);
        } finally {
            if(process.isAlive()){
                process.toHandle().descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                process.waitFor(4,TimeUnit.SECONDS);
            }
        }
    }

    static void exchange(Process process,String input,Runnable guard,
                         Supplier<NativeCodCohortProof.CollectionReference> readReceipt) throws Exception {
        try(var out=process.outputWriter(StandardCharsets.UTF_8);var in=process.inputReader(StandardCharsets.US_ASCII)){
            guard.run();
            out.write(input);out.newLine();out.flush();
            for(String stage:List.of("release","before1","after1","before2","after2","review","confirm",
                    "receipt","reference","delivered1","delivered2")){
                guard.run();
                System.out.println("TEST_E_OBSERVE_"+stage.toUpperCase(Locale.ROOT));
                // A partial stdout frame must not suspend expiry or revocation checks.
                int offset=0;
                boolean cr=false;
                while(true){
                    guard.run();
                    if(!in.ready()){
                        if(!process.isAlive()) throw new IllegalStateException("E_STOP_RECONCILE_ORIGINAL_"+stage);
                        process.waitFor(100,TimeUnit.MILLISECONDS);
                        continue;
                    }
                    int ch=in.read();
                    if(offset==stage.length() && ch=='\n') break;
                    if(offset==stage.length() && ch=='\r' && !cr){cr=true; continue;}
                    if(offset>=stage.length() || ch!=stage.charAt(offset++))
                        throw new IllegalStateException("E_STOP_RECONCILE_ORIGINAL_"+stage);
                }
                guard.run();
                if(stage.equals("receipt")){
                    var original=Objects.requireNonNull(readReceipt.get());
                    guard.run();
                    out.write(JSON.writeValueAsString(original));out.newLine();out.flush();
                }
            }
            if(!process.waitFor(5,TimeUnit.SECONDS) || process.exitValue()!=0 || in.ready())
                throw new IllegalStateException("E_UNVERIFIED_COLLECTION");
            guard.run();
        }
    }
}
