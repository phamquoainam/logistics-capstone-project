package com.argopost.nativetest;

import java.security.cert.CertificateException;
import java.util.Map;

/** Same immutable build/APK and original deadline checks on every request,
 * including reused TLS connections. No authority is created or renewed here. */
public final class RuntimeBinding {
  private final String build, apk;
  private final long before, after;
  public RuntimeBinding(String build, String apk, long before, long after) {
    if (!build.matches("[a-f0-9]{64}") || !apk.matches("[a-f0-9]{64}") || before >= after) throw new IllegalArgumentException();
    this.build = build; this.apk = apk; this.before = before; this.after = after;
  }
  public void check(Map<String, Object> r, long now) throws CertificateException {
    Object schema = r.get("schemaVersion"), expiry = r.get("authorityExpiresAtEpochMs"), receipt = r.get("authorityReceiptSha256");
    if (r.size() != 7 || !(schema instanceof Integer || schema instanceof Long) || ((Number)schema).longValue() != 1
        || !"SHARED_TARGET".equals(r.get("profile")) || !"READY".equals(r.get("phase"))
        || !build.equals(r.get("buildBindingSha256")) || !apk.equals(r.get("apkSha256"))
        || !(receipt instanceof String) || !((String)receipt).matches("[a-f0-9]{64}")
        || !(expiry instanceof Integer || expiry instanceof Long) || now < before
        || now >= ((Number)expiry).longValue() || ((Number)expiry).longValue() > after) {
      throw new CertificateException("NATIVE_SHARED_RUNTIME_DENIED");
    }
  }
}
