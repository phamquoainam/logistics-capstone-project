package com.argopost.nativetest;

import java.net.Socket;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPublicKey;
import java.util.Arrays;
import java.util.List;
import javax.net.ssl.*;

/** Generated into src/debug only. The platform verifier is retained for every
 * other host. The private CA is usable only for one exact loopback leaf/host. */
public final class ExactLeafTrustManager extends X509ExtendedTrustManager {
  public interface Authority { void check() throws CertificateException; }
  private final X509TrustManager system, target;
  private final X509Certificate ca, leaf;
  private final byte[] caDer, leafDer;
  private final String host;
  private final int port;
  private final Authority authority;

  public ExactLeafTrustManager(X509TrustManager system, X509Certificate ca,
      X509Certificate leaf, String host, int port, Authority authority) throws Exception {
    if (!("localhost".equals(host) || "127.0.0.1".equals(host)) || port < 1 || port > 65535) throw denied();
    this.system = system; this.ca = ca; this.leaf = leaf; this.host = host;
    this.port = port; this.authority = authority; this.caDer = ca.getEncoded(); this.leafDer = leaf.getEncoded();
    validateCertificates();
    KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType()); store.load(null);
    store.setCertificateEntry("existing-target-ca", ca);
    this.target = manager(store);
  }
  public static X509TrustManager manager(KeyStore store) throws Exception {
    TrustManagerFactory f = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
    f.init(store);
    for (TrustManager m : f.getTrustManagers()) if (m instanceof X509TrustManager) return (X509TrustManager)m;
    throw denied();
  }
  private static CertificateException denied() { return new CertificateException("NATIVE_SHARED_TLS_DENIED"); }
  private void validateCertificates() throws Exception {
    ca.checkValidity(); leaf.checkValidity();
    if (ca.getBasicConstraints() < 0 || leaf.getBasicConstraints() >= 0
        || !(ca.getPublicKey() instanceof RSAPublicKey) || !(leaf.getPublicKey() instanceof RSAPublicKey)
        || ((RSAPublicKey)ca.getPublicKey()).getModulus().bitLength() != 3072
        || ((RSAPublicKey)leaf.getPublicKey()).getModulus().bitLength() != 3072
        || !ca.getSubjectX500Principal().equals(ca.getIssuerX500Principal())
        || !leaf.getIssuerX500Principal().equals(ca.getSubjectX500Principal())
        || leaf.getExtendedKeyUsage() == null || !leaf.getExtendedKeyUsage().contains("1.3.6.1.5.5.7.3.1")) throw denied();
    ca.verify(ca.getPublicKey()); leaf.verify(ca.getPublicKey());
    boolean matches = false;
    if (leaf.getSubjectAlternativeNames() != null) for (List<?> san : leaf.getSubjectAlternativeNames()) {
      if ((Integer.valueOf(2).equals(san.get(0)) && "localhost".equals(host)
          || Integer.valueOf(7).equals(san.get(0)) && "127.0.0.1".equals(host)) && host.equals(san.get(1))) matches = true;
    }
    if (!matches) throw denied();
  }
  private void exact(X509Certificate[] chain, String authType) throws CertificateException {
    authority.check();
    try {
      validateCertificates();
      if (chain == null || chain.length < 1 || chain.length > 2
          || !MessageDigest.isEqual(chain[0].getEncoded(), leafDer)
          || chain.length == 2 && !MessageDigest.isEqual(chain[1].getEncoded(), caDer)) throw denied();
      target.checkServerTrusted(chain, authType);
      authority.check();
    } catch (CertificateException e) { throw e; }
      catch (Exception e) { throw denied(); }
  }
  private boolean bound(String peer) { return host.equals(peer); }
  private String peer(Socket socket) {
    if (!(socket instanceof SSLSocket)) return null;
    SSLSession session = ((SSLSocket)socket).getHandshakeSession();
    return session == null ? null : session.getPeerHost();
  }
  @Override public void checkServerTrusted(X509Certificate[] c, String a, Socket s) throws CertificateException {
    if (bound(peer(s))) { if (s.getPort() != port) throw denied(); exact(c, a); }
    else if (system instanceof X509ExtendedTrustManager) ((X509ExtendedTrustManager)system).checkServerTrusted(c, a, s);
    else system.checkServerTrusted(c, a);
  }
  @Override public void checkServerTrusted(X509Certificate[] c, String a, SSLEngine e) throws CertificateException {
    if (e != null && bound(e.getPeerHost())) { if (e.getPeerPort() != port) throw denied(); exact(c, a); }
    else if (system instanceof X509ExtendedTrustManager) ((X509ExtendedTrustManager)system).checkServerTrusted(c, a, e);
    else system.checkServerTrusted(c, a);
  }
  // Android X509TrustManagerExtensions/OkHttp chain cleaner retains the hostname.
  public List<X509Certificate> checkServerTrusted(X509Certificate[] c, String a, String h) throws CertificateException {
    if (bound(h)) { exact(c, a); return Arrays.asList(leaf, ca); }
    system.checkServerTrusted(c, a); return Arrays.asList(c);
  }
  @Override public void checkServerTrusted(X509Certificate[] c, String a) throws CertificateException {
    // No peer binding: never fall back to the private CA.
    system.checkServerTrusted(c, a);
  }
  @Override public void checkClientTrusted(X509Certificate[] c, String a) throws CertificateException { system.checkClientTrusted(c, a); }
  @Override public void checkClientTrusted(X509Certificate[] c, String a, Socket s) throws CertificateException {
    if (system instanceof X509ExtendedTrustManager) ((X509ExtendedTrustManager)system).checkClientTrusted(c, a, s);
    else system.checkClientTrusted(c, a);
  }
  @Override public void checkClientTrusted(X509Certificate[] c, String a, SSLEngine e) throws CertificateException {
    if (system instanceof X509ExtendedTrustManager) ((X509ExtendedTrustManager)system).checkClientTrusted(c, a, e);
    else system.checkClientTrusted(c, a);
  }
  @Override public X509Certificate[] getAcceptedIssuers() { return system.getAcceptedIssuers(); }
}
