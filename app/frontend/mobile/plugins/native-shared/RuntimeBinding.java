package com.argopost.nativetest;

import java.security.cert.CertificateException;
import java.util.Map;

/** Same immutable build/APK and original deadline checks on every request,
 * including reused TLS connections. No authority is created or renewed here. */
public final class RuntimeBinding {
  private final String build, apk;
  private final long before, after;
  private String originalReceipt;
  private long originalExpiry;
  public RuntimeBinding(String build, String apk, long before, long after) {
    if (!build.matches("[a-f0-9]{64}") || !apk.matches("[a-f0-9]{64}") || before >= after) throw new IllegalArgumentException();
    this.build = build; this.apk = apk; this.before = before; this.after = after;
  }
  public synchronized void check(Map<String, Object> r, long now) throws CertificateException {
    if (r == null) throw new CertificateException("NATIVE_SHARED_RUNTIME_DENIED");
    Object schema = r.get("schemaVersion"), expiry = r.get("authorityExpiresAtEpochMs"), receipt = r.get("authorityReceiptSha256");
    if (r.size() != 7 || !(schema instanceof Integer || schema instanceof Long) || ((Number)schema).longValue() != 1
        || !"SHARED_TARGET".equals(r.get("profile")) || !"READY".equals(r.get("phase"))
        || !build.equals(r.get("buildBindingSha256")) || !apk.equals(r.get("apkSha256"))
        || !(receipt instanceof String) || !((String)receipt).matches("[a-f0-9]{64}")
        || !(expiry instanceof Integer || expiry instanceof Long) || now < before
        || now >= ((Number)expiry).longValue() || ((Number)expiry).longValue() > after) {
      throw new CertificateException("NATIVE_SHARED_RUNTIME_DENIED");
    }
    long until = ((Number)expiry).longValue();
    // Latch one fully valid context atomically; a mutable READY reread never
    // supplies a replacement receipt or a different (even shorter) deadline.
    if (originalReceipt == null) {
      originalReceipt = (String)receipt; originalExpiry = until;
    } else if (!originalReceipt.equals(receipt) || originalExpiry != until || now >= originalExpiry) {
      throw new CertificateException("NATIVE_SHARED_RUNTIME_DENIED");
    }
  }
}
