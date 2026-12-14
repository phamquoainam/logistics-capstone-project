package com.argopost.nativetest;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import java.io.*;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.util.concurrent.*;
import org.json.JSONObject;

/** Isolated Android Gate/JSON/app-private-file component runner. Synthetic
 * Context and source-file hash only: no installed app, genuine READY or target. */
public final class AndroidBootstrapGateCases {
  static final String READY = "argopost-native-shared-ready.json", ORIGINAL = "argopost-native-shared-original.json";
  static final String BINDING = "a".repeat(64), RECEIPT = "c".repeat(64);
  static byte[] bytes(File f) throws Exception { return Files.readAllBytes(f.toPath()); }
  static String sha(File f) throws Exception {
    StringBuilder out = new StringBuilder(); for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes(f))) out.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
    return out.toString();
  }
  static void write(File f, JSONObject data) throws Exception {
    try (FileOutputStream out = new FileOutputStream(f)) { out.write(data.toString().getBytes(StandardCharsets.UTF_8)); out.getFD().sync(); }
  }
  static Object gate(File directory, File source, long before, long after) throws Exception {
    Context c = new ContextWrapper(null) {
      @Override public File getFilesDir() { return directory; }
      @Override public ApplicationInfo getApplicationInfo() {
        ApplicationInfo a = new ApplicationInfo(); a.flags = ApplicationInfo.FLAG_DEBUGGABLE; a.sourceDir = source.toString(); return a;
      }
    };
    JSONObject build = new JSONObject().put("origin", "https://127.0.0.1:21443").put("buildBindingSha256", BINDING)
      .put("certificateNotBeforeEpochMs", before).put("certificateNotAfterEpochMs", after);
    Class<?> type = Class.forName("com.argopost.nativetest.SharedTrustBootstrap$Gate");
    Constructor<?> constructor = type.getDeclaredConstructor(Context.class, JSONObject.class); constructor.setAccessible(true);
    return constructor.newInstance(c, build);
  }
  static void check(Object gate, boolean accepted) throws Exception {
    Method method = gate.getClass().getDeclaredMethod("check"); method.setAccessible(true);
    try { method.invoke(gate); if (!accepted) throw new AssertionError("BOOTSTRAP_SHOULD_DENY"); }
    catch (InvocationTargetException e) {
      if (accepted || !(e.getCause() instanceof CertificateException)) throw e;
    }
  }
  static JSONObject ready(File source, String receipt, long expiry) throws Exception {
    return new JSONObject().put("schemaVersion", 1).put("profile", "SHARED_TARGET").put("phase", "READY")
      .put("buildBindingSha256", BINDING).put("apkSha256", sha(source)).put("authorityReceiptSha256", receipt)
      .put("authorityExpiresAtEpochMs", expiry);
  }
  public static void main(String[] args) throws Exception {
    File base = new File(args[0], "bootstrap-gate-case"); if (!base.mkdir()) throw new AssertionError("FIXTURE_NOT_EMPTY");
    File source = new File(args[1]), r = new File(base, READY), original = new File(base, ORIGINAL);
    long now = System.currentTimeMillis(), after = now + 600000;
    try {
      Object first = gate(base, source, now - 60000, after);
      JSONObject issued = ready(source, RECEIPT, System.currentTimeMillis() + 3000);
      write(r, new JSONObject(issued.toString()).put("phase", "PREPARED")); check(first, false);
      if (original.exists()) throw new AssertionError("INVALID_FIRST_READ_ANCHORED");
      write(r, issued); check(first, true); byte[] retained = bytes(original);
      write(r, new JSONObject(issued.toString()).put("authorityReceiptSha256", "d".repeat(64))); check(first, false);
      write(r, new JSONObject(issued.toString()).put("authorityExpiresAtEpochMs", after - 1)); check(first, false);
      Object restarted = gate(base, source, now - 60000, after); check(restarted, false);
      write(r, issued); check(restarted, true);
      if (!MessageDigest.isEqual(retained, bytes(original))) throw new AssertionError("ORIGINAL_REWRITTEN");
      long remaining = issued.getLong("authorityExpiresAtEpochMs") - System.currentTimeMillis(); if (remaining > 0) Thread.sleep(remaining + 1);
      write(r, new JSONObject(issued.toString()).put("authorityExpiresAtEpochMs", after - 1));
      check(first, false); check(gate(base, source, now - 60000, after), false);
      // Explicit controller reset plus a new context is distinct from READY edit.
      if (!r.delete() || !original.delete()) throw new AssertionError("EXPLICIT_RESET_FAILED");
      write(r, ready(source, "e".repeat(64), after - 1)); check(first, false);
      if (original.exists()) throw new AssertionError("OLD_CONTEXT_RENEWED");
      Object newWindow = gate(base, source, now - 60000, after); check(newWindow, true);
      // A partial/corrupt retained context must never recover from mutable READY.
      write(original, new JSONObject()); check(newWindow, false); check(gate(base, source, now - 60000, after), false);
      if (!original.delete()) throw new AssertionError();
      Object concurrent = gate(base, source, now - 60000, after);
      ExecutorService pool = Executors.newFixedThreadPool(2); CountDownLatch start = new CountDownLatch(1);
      try {
        Future<?> a = pool.submit(() -> { try { start.await(); check(concurrent, true); } catch (Exception e) { throw new RuntimeException(e); } });
        Future<?> b = pool.submit(() -> { try { start.await(); check(concurrent, true); } catch (Exception e) { throw new RuntimeException(e); } });
        start.countDown(); a.get(5, TimeUnit.SECONDS); b.get(5, TimeUnit.SECONDS);
      } finally { pool.shutdownNow(); }
      if (!new JSONObject(new String(bytes(original), StandardCharsets.UTF_8)).getString("authorityReceiptSha256").equals("e".repeat(64))) throw new AssertionError();
      System.out.println("ANDROID_BOOTSTRAP_ORIGINAL_CONTEXT_PASS API=" + Build.VERSION.SDK_INT
        + "; actual Gate/JSON durable original, receipt/expiry drift, reconstruction, expiry, reset, corrupt file and concurrent read cases");
    } finally { if (r.exists() && !r.delete() || original.exists() && !original.delete() || !base.delete()) throw new AssertionError("FIXTURE_CLEANUP_FAILED"); }
  }
}
