package com.argopost.nativetest;

import java.security.cert.CertificateException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Component lifecycle fixtures, no actual authority/target/APK or Android. */
public final class RuntimeBindingCases {
  static void rejects(RuntimeBinding binding, Map<String,Object> r, long now) throws Exception {
    try { binding.check(r, now); } catch (CertificateException expected) { return; }
    throw new AssertionError("RUNTIME_SHOULD_DENY");
  }
  public static void main(String[] args) throws Exception {
    RuntimeBinding binding = new RuntimeBinding("a".repeat(64), "b".repeat(64), 100, 1000);
    Map<String,Object> ready = new HashMap<>(Map.of("schemaVersion", 1, "profile", "SHARED_TARGET", "phase", "READY",
      "buildBindingSha256", "a".repeat(64), "apkSha256", "b".repeat(64), "authorityReceiptSha256", "c".repeat(64), "authorityExpiresAtEpochMs", 900L));
    binding.check(ready, 101); binding.check(ready, 899);
    Map<String,Object> extension = new HashMap<>(ready); extension.put("authorityExpiresAtEpochMs", 950L);
    rejects(binding, extension, 925);
    rejects(binding, extension, 101);
    Map<String,Object> replacement = new HashMap<>(ready); replacement.put("authorityReceiptSha256", "d".repeat(64));
    rejects(binding, replacement, 101);
    Map<String,Object> shortened = new HashMap<>(ready); shortened.put("authorityExpiresAtEpochMs", 850L);
    rejects(binding, shortened, 101);
    // Same instance/previously valid inputs cannot escape expiry on connection reuse.
    rejects(binding, ready, 900); rejects(binding, ready, 99);
    for (String phase : List.of("PREPARED", "CLOSED", "UNKNOWN")) { Map<String,Object> r = new HashMap<>(ready); r.put("phase", phase); rejects(binding, r, 101); }
    for (String key : List.of("apkSha256", "buildBindingSha256", "authorityReceiptSha256", "profile", "schemaVersion", "authorityExpiresAtEpochMs")) {
      Map<String,Object> r = new HashMap<>(ready); r.remove(key); rejects(binding, r, 101);
      r = new HashMap<>(ready); r.put(key, "substitution"); rejects(binding, r, 101);
    }
    for (Object expiry : List.of(1001L, 101L, 900.5, Double.NaN, "900")) { Map<String,Object> r = new HashMap<>(ready); r.put("authorityExpiresAtEpochMs", expiry); rejects(binding, r, 101); }
    Map<String,Object> unknown = new HashMap<>(ready); unknown.put("password", "never-serialize"); rejects(binding, unknown, 101);
    // Restart restores the separately retained original BEFORE mutable READY.
    RuntimeBinding restarted = new RuntimeBinding("a".repeat(64), "b".repeat(64), 100, 1000);
    restarted.check(ready, 101); rejects(restarted, replacement, 101); rejects(restarted, extension, 925);
    // Only an explicitly new issued context may accept a separately authorized
    // window; no file edit renews either existing binding above.
    RuntimeBinding newWindow = new RuntimeBinding("a".repeat(64), "b".repeat(64), 100, 1000);
    Map<String,Object> newlyIssued = new HashMap<>(extension); newlyIssued.put("authorityReceiptSha256", "e".repeat(64));
    newWindow.check(newlyIssued, 925); rejects(newWindow, ready, 101);
    RuntimeBinding unissued = new RuntimeBinding("a".repeat(64), "b".repeat(64), 100, 1000);
    rejects(unissued, unknown, 101); unissued.check(ready, 101);
    for (int i = 0; i < 32; i++) {
      RuntimeBinding concurrent = new RuntimeBinding("a".repeat(64), "b".repeat(64), 100, 1000);
      CountDownLatch start = new CountDownLatch(1); AtomicInteger accepted = new AtomicInteger();
      ExecutorService pool = Executors.newFixedThreadPool(2);
      try {
        List<Future<?>> futures = new ArrayList<>();
        for (Map<String,Object> candidate : List.of(ready, newlyIssued)) futures.add(pool.submit(() -> {
          try { start.await(); concurrent.check(candidate, 101); accepted.incrementAndGet(); }
          catch (CertificateException expected) { /* competing context must deny */ }
          catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new RuntimeException(e); }
        }));
        start.countDown(); for (Future<?> f : futures) f.get(5, TimeUnit.SECONDS);
        if (accepted.get() != 1) throw new AssertionError("CONTEXT_LATCH_NOT_ATOMIC");
      } finally { pool.shutdownNow(); }
    }
    System.out.println("RUNTIME_BINDING_FIXTURES_PASS; original receipt/deadline drift, expiry/reuse, restart restoration and concurrent first binding deny");
  }
}
