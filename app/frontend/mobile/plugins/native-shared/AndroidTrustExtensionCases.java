package com.argopost.nativetest;

import android.net.http.X509TrustManagerExtensions;
import android.os.Build;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.cert.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Optional existing-SDK Android component runner. Never generated into the app;
 * it uses isolated ephemeral TLS fixtures, no genuine READY or business records. */
public final class AndroidTrustExtensionCases {
  interface Checked { void run() throws Exception; }
  static void rejects(Checked check) throws Exception {
    try { check.run(); } catch (CertificateException expected) { return; }
    throw new AssertionError("ANDROID_TRUST_SHOULD_DENY");
  }
  public static void main(String[] args) throws Exception {
    ExactLeafHandshakeCases.main(args);
    RuntimeBindingCases.main(new String[0]);
    Path dir = Path.of(args[0]);
    X509Certificate ca = ExactLeafHandshakeCases.cert(dir.resolve("ca.pem"));
    X509Certificate leaf = ExactLeafHandshakeCases.cert(dir.resolve("leaf.pem"));
    X509Certificate other = ExactLeafHandshakeCases.cert(dir.resolve("other.pem"));
    X509Certificate reissue = ExactLeafHandshakeCases.cert(dir.resolve("reissue.pem"));
    AtomicBoolean current = new AtomicBoolean(true);
    ExactLeafTrustManager trust = new ExactLeafTrustManager(ExactLeafTrustManager.manager(null), ca, leaf, "127.0.0.1", 21443,
      () -> { if (!current.get()) throw new CertificateException("FIXTURE_CLOSED"); });
    X509TrustManagerExtensions extensions = new X509TrustManagerExtensions(trust);
    List<X509Certificate> chain = extensions.checkServerTrusted(new X509Certificate[]{leaf, ca}, "RSA", "127.0.0.1");
    if (chain.size() != 2 || !MessageDigest.isEqual(chain.get(0).getEncoded(), leaf.getEncoded())
        || !MessageDigest.isEqual(chain.get(1).getEncoded(), ca.getEncoded())) throw new AssertionError("ANDROID_ORDERED_CHAIN_MISMATCH");
    rejects(() -> extensions.checkServerTrusted(new X509Certificate[]{other, ca}, "RSA", "127.0.0.1"));
    rejects(() -> extensions.checkServerTrusted(new X509Certificate[]{reissue, ca}, "RSA", "127.0.0.1"));
    rejects(() -> extensions.checkServerTrusted(new X509Certificate[]{leaf, ca}, "RSA", "localhost"));
    current.set(false);
    rejects(() -> extensions.checkServerTrusted(new X509Certificate[]{leaf, ca}, "RSA", "127.0.0.1"));
    System.out.println("ANDROID_TRUST_EXTENSIONS_PASS API=" + Build.VERSION.SDK_INT + "; positive ordered chain and same-CA/reissue/host/closed negatives");
  }
}
