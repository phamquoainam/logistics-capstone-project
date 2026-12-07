package com.argopost.nativetest;

import java.security.cert.CertificateException;
import java.util.*;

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
    // Same instance/previously valid inputs cannot escape expiry on connection reuse.
    rejects(binding, ready, 900); rejects(binding, ready, 99);
    for (String phase : List.of("PREPARED", "CLOSED", "UNKNOWN")) { Map<String,Object> r = new HashMap<>(ready); r.put("phase", phase); rejects(binding, r, 101); }
    for (String key : List.of("apkSha256", "buildBindingSha256", "authorityReceiptSha256", "profile", "schemaVersion", "authorityExpiresAtEpochMs")) {
      Map<String,Object> r = new HashMap<>(ready); r.remove(key); rejects(binding, r, 101);
      r = new HashMap<>(ready); r.put(key, "substitution"); rejects(binding, r, 101);
    }
    for (Object expiry : List.of(1001L, 101L, 900.5, Double.NaN, "900")) { Map<String,Object> r = new HashMap<>(ready); r.put("authorityExpiresAtEpochMs", expiry); rejects(binding, r, 101); }
    Map<String,Object> unknown = new HashMap<>(ready); unknown.put("password", "never-serialize"); rejects(binding, unknown, 101);
    System.out.println("RUNTIME_BINDING_FIXTURES_PASS; original expiry/reused-connection, PREPARED/CLOSED, wrong APK/build and missing inputs deny");
  }
}
