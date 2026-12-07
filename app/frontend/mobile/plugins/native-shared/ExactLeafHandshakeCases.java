package com.argopost.nativetest;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.security.cert.*;
import java.util.concurrent.*;
import javax.net.ssl.*;

/** Ephemeral loopback TLS fixtures only, never generated into the Android app. */
public final class ExactLeafHandshakeCases {
  static X509Certificate cert(Path p) throws Exception {
    try (InputStream in = Files.newInputStream(p)) { return (X509Certificate)CertificateFactory.getInstance("X.509").generateCertificate(in); }
  }
  static void handshake(Path serverStore, char[] password, X509Certificate ca, X509Certificate leaf,
      String host, boolean current, boolean expected) throws Exception {
    handshake(serverStore, password, ca, leaf, host, current, expected, false);
  }
  static void handshake(Path serverStore, char[] password, X509Certificate ca, X509Certificate leaf,
      String host, boolean current, boolean expected, boolean wrongPort) throws Exception {
    KeyStore ks = KeyStore.getInstance("PKCS12"); try (InputStream in = Files.newInputStream(serverStore)) { ks.load(in, password); }
    KeyManagerFactory km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()); km.init(ks, password);
    SSLContext server = SSLContext.getInstance("TLS"); server.init(km.getKeyManagers(), null, null);
    try (SSLServerSocket listener = (SSLServerSocket)server.getServerSocketFactory().createServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      int pinPort = wrongPort ? (listener.getLocalPort() == 65535 ? 65534 : listener.getLocalPort() + 1) : listener.getLocalPort();
      ExactLeafTrustManager trust = new ExactLeafTrustManager(ExactLeafTrustManager.manager(null), ca, leaf, "127.0.0.1", pinPort,
        () -> { if (!current) throw new CertificateException("FIXTURE_AUTHORITY_CLOSED"); });
      SSLContext client = SSLContext.getInstance("TLS"); client.init(null, new TrustManager[]{trust}, null);
      listener.setSoTimeout(5000);
      ExecutorService pool = Executors.newSingleThreadExecutor();
      Future<?> accepted = pool.submit(() -> { try (SSLSocket s = (SSLSocket)listener.accept()) { s.setSoTimeout(5000); s.startHandshake(); } catch (IOException e) { /* expected client rejection */ } });
      boolean success = false;
      try (Socket raw = new Socket("127.0.0.1", listener.getLocalPort());
           SSLSocket socket = (SSLSocket)client.getSocketFactory().createSocket(raw, host, listener.getLocalPort(), true)) {
        socket.setSoTimeout(5000); SSLParameters p = socket.getSSLParameters(); p.setEndpointIdentificationAlgorithm("HTTPS"); socket.setSSLParameters(p);
        try { socket.startHandshake(); success = true; } catch (SSLException e) { /* expected negatives */ }
      } finally { accepted.get(6, TimeUnit.SECONDS); pool.shutdownNow(); }
      if (success != expected) throw new AssertionError("TLS_OUTCOME_MISMATCH");
    }
  }
  public static void main(String[] args) throws Exception {
    Path dir = Path.of(args[0]);
    char[] password = (args.length > 1 ? Files.readString(Path.of(args[1])) : System.getenv("NATIVE_SHARED_FIXTURE_PASSWORD")).toCharArray();
    X509Certificate ca = cert(dir.resolve("ca.pem")), leaf = cert(dir.resolve("leaf.pem"));
    X509Certificate reissue = cert(dir.resolve("reissue.pem")), other = cert(dir.resolve("other.pem"));
    if (!MessageDigest.isEqual(leaf.getPublicKey().getEncoded(), reissue.getPublicKey().getEncoded())
        || MessageDigest.isEqual(leaf.getEncoded(), reissue.getEncoded())) throw new AssertionError("SAME_KEY_REISSUE_FIXTURE_INVALID");
    leaf.verify(ca.getPublicKey()); reissue.verify(ca.getPublicKey()); other.verify(ca.getPublicKey());
    handshake(dir.resolve("leaf.p12"), password, ca, leaf, "127.0.0.1", true, true);
    handshake(dir.resolve("other.p12"), password, ca, leaf, "127.0.0.1", true, false);
    handshake(dir.resolve("reissue.p12"), password, ca, leaf, "127.0.0.1", true, false);
    handshake(dir.resolve("foreign.p12"), password, ca, leaf, "127.0.0.1", true, false);
    handshake(dir.resolve("leaf.p12"), password, ca, leaf, "localhost", true, false);
    handshake(dir.resolve("leaf.p12"), password, ca, leaf, "127.0.0.1", false, false);
    handshake(dir.resolve("leaf.p12"), password, ca, leaf, "127.0.0.1", true, false, true);
    System.out.println("TLS_FIXTURES_PASS 7; same-CA wrong-leaf, same-key reissue and wrong port actually rejected during handshake");
  }
}
