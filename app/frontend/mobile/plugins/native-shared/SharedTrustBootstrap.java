package com.argopost.nativetest;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.database.Cursor;
import android.net.Uri;
import com.facebook.react.modules.network.OkHttpClientProvider;
import java.io.*;
import java.security.MessageDigest;
import java.security.cert.*;
import javax.net.ssl.*;
import okhttp3.HttpUrl;
import okhttp3.Response;
import org.json.JSONObject;

/** Non-exported debug provider runs before Application.onCreate/React networking.
 * Public build inputs grant no runtime authority; missing READY denies HTTPS. */
public final class SharedTrustBootstrap extends ContentProvider {
  public static final String READY_FILE = "argopost-native-shared-ready.json";
  public static final String ORIGINAL_FILE = "argopost-native-shared-original.json";
  private static IOException denied() { return new IOException("NATIVE_SHARED_RUNTIME_DENIED"); }
  private static String hex(byte[] value) {
    StringBuilder out = new StringBuilder(); for (byte b : value) out.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
    return out.toString();
  }
  private static String sha(File file) throws Exception {
    MessageDigest d = MessageDigest.getInstance("SHA-256");
    try (InputStream in = new FileInputStream(file)) { byte[] b = new byte[32768]; for (int n; (n = in.read(b)) != -1;) d.update(b, 0, n); }
    return hex(d.digest());
  }
  private static JSONObject json(InputStream in) throws Exception {
    try (InputStream source = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      byte[] b = new byte[1024]; for (int n; (n = source.read(b)) != -1;) { if (out.size() + n > 4096) throw denied(); out.write(b, 0, n); }
      return new JSONObject(out.toString("UTF-8"));
    }
  }
  private static InputStream resource(Context c, String name) throws Exception {
    int id = c.getResources().getIdentifier(name, "raw", c.getPackageName());
    if (id == 0) throw denied(); return c.getResources().openRawResource(id);
  }
  private static X509Certificate certificate(Context c, String name) throws Exception {
    try (InputStream in = resource(c, name)) { return (X509Certificate)CertificateFactory.getInstance("X.509").generateCertificate(in); }
  }
  private static final class Gate implements ExactLeafTrustManager.Authority {
    final File ready, original; final RuntimeBinding binding; final HttpUrl origin;
    Gate(Context c, JSONObject build) throws Exception {
      ApplicationInfo app = c.getApplicationInfo();
      if ((app.flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0 || app.splitSourceDirs != null && app.splitSourceDirs.length != 0) throw denied();
      this.origin = HttpUrl.get(build.getString("origin"));
      File base = c.getFilesDir().getCanonicalFile(); this.ready = new File(base, READY_FILE);
      this.original = new File(base, ORIGINAL_FILE);
      this.binding = new RuntimeBinding(build.getString("buildBindingSha256"), sha(new File(app.sourceDir)),
        build.getLong("certificateNotBeforeEpochMs"), build.getLong("certificateNotAfterEpochMs"));
    }
    private JSONObject read(File file) throws Exception {
      if (!file.isFile() || !file.getCanonicalFile().equals(file) || file.length() > 4096) throw denied();
      return json(new FileInputStream(file));
    }
    private java.util.Map<String,Object> values(JSONObject r) throws Exception {
      java.util.Map<String,Object> values = new java.util.HashMap<>();
      for (java.util.Iterator<String> keys = r.keys(); keys.hasNext();) { String k = keys.next(); values.put(k, r.get(k)); }
      return values;
    }
    @Override public synchronized void check() throws CertificateException {
      try {
        JSONObject r = read(ready);
        if (!original.getCanonicalFile().equals(original)) throw denied();
        if (!original.exists()) {
          binding.check(values(r), System.currentTimeMillis());
          // Create once, never replace from READY. A crash/partial/foreign file
          // remains fail-closed. The original context survives app restarts.
          if (original.createNewFile()) {
            try (FileOutputStream out = new FileOutputStream(original)) {
              out.write(r.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)); out.getFD().sync();
            }
          }
        }
        binding.check(values(read(original)), System.currentTimeMillis());
        binding.check(values(r), System.currentTimeMillis());
      } catch (Exception e) { throw new CertificateException("NATIVE_SHARED_RUNTIME_DENIED"); }
    }
    boolean target(HttpUrl url) throws IOException {
      if (!url.isHttps() || !(url.host().equals("localhost") || url.host().equals("127.0.0.1"))) return false;
      if (!url.host().equals(origin.host()) || url.port() != origin.port()) throw denied();
      return true;
    }
  }
  @Override public boolean onCreate() {
    try {
      Context c = getContext(); if (c == null) throw denied();
      JSONObject build = json(resource(c, "argopost_native_shared_build"));
      if (build.length() != 8 || build.getInt("schemaVersion") != 1 || !"SHARED_TARGET".equals(build.getString("profile"))) throw denied();
      Gate gate = new Gate(c, build);
      X509Certificate ca = certificate(c, "argopost_native_shared_ca"), leaf = certificate(c, "argopost_native_shared_leaf");
      if (!build.getString("caDerSha256").equals(hex(MessageDigest.getInstance("SHA-256").digest(ca.getEncoded())))
          || !build.getString("certificateDerSha256").equals(hex(MessageDigest.getInstance("SHA-256").digest(leaf.getEncoded())))) throw denied();
      // Build resources are the validated, frozen public material in this APK.
      ExactLeafTrustManager trust = new ExactLeafTrustManager(ExactLeafTrustManager.manager(null), ca, leaf, gate.origin.host(), gate.origin.port(), gate);
      SSLContext ssl = SSLContext.getInstance("TLS"); ssl.init(null, new TrustManager[]{trust}, null);
      OkHttpClientProvider.setOkHttpClientFactory(() -> OkHttpClientProvider.createClientBuilder(c)
        .sslSocketFactory(ssl.getSocketFactory(), trust)
        .addInterceptor(chain -> {
          boolean target = gate.target(chain.request().url());
          try { if (target) gate.check(); } catch (CertificateException e) { throw denied(); }
          Response response = chain.proceed(chain.request());
          try { if (target) gate.check(); return response; }
          catch (CertificateException e) { response.close(); throw denied(); }
        })
        .addNetworkInterceptor(chain -> {
          // Redirect/retry/reused-connection requests must also recheck the gate.
          boolean target = gate.target(chain.request().url());
          if (gate.target(chain.call().request().url()) && !target) throw denied();
          try { if (target) gate.check(); } catch (CertificateException e) { throw denied(); }
          // HTTP/2 coalescing must not reuse the private leaf for its extra SANs.
          if (!target && chain.connection() != null && chain.connection().handshake() != null) {
            java.util.List<java.security.cert.Certificate> peers = chain.connection().handshake().peerCertificates();
            try { if (!peers.isEmpty() && MessageDigest.isEqual(peers.get(0).getEncoded(), leaf.getEncoded())) throw denied(); }
            catch (CertificateEncodingException e) { throw denied(); }
          }
          Response response = chain.proceed(chain.request());
          try { if (target) gate.check(); return response; }
          catch (CertificateException e) { response.close(); throw denied(); }
        }).build());
      return true;
    } catch (Exception e) { throw new IllegalStateException("NATIVE_SHARED_CONFIGURATION_DENIED"); }
  }
  @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
  @Override public String getType(Uri u) { return null; }
  @Override public Uri insert(Uri u, ContentValues v) { throw new UnsupportedOperationException(); }
  @Override public int delete(Uri u, String s, String[] a) { throw new UnsupportedOperationException(); }
  @Override public int update(Uri u, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
}
