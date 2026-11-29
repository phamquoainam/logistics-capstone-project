import com.elogistic.backend.platform.api.PrivateEvidenceScreening;
import com.elogistic.backend.platform.internal.infrastructure.ClamAvEvidenceScreening;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import javax.imageio.ImageIO;

/** Docker-only synthetic probe. No credentials, private files, AWS, DB or product writes. */
public class ClamAvReadinessProbe {
    private static String request(String command, byte[] content) throws IOException {
        try (var socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", 3310), 3000);
            socket.setSoTimeout(5000);
            var output = new DataOutputStream(socket.getOutputStream());
            output.write(("z" + command + "\0").getBytes(StandardCharsets.US_ASCII));
            if (content != null) {
                output.writeInt(content.length);
                output.write(content);
                output.writeInt(0);
            }
            output.flush();
            var answer = new ByteArrayOutputStream();
            for (int n = 0; n < 256; n++) {
                int value = socket.getInputStream().read();
                if (value == 0) return answer.toString(StandardCharsets.US_ASCII);
                if (value < 0) throw new IOException("SCANNER_RESPONSE_TRUNCATED");
                answer.write(value);
            }
            throw new IOException("SCANNER_RESPONSE_TOO_LARGE");
        }
    }
    private static void require(boolean result, String code) {
        if (!result) throw new IllegalStateException(code);
    }
    public static void main(String[] arguments) throws Exception {
        require(arguments.length == 0, "SCANNER_PROBE_ARGUMENTS_NOT_ACCEPTED");
        require("PONG".equals(request("PING", null)), "SCANNER_PING_FAILED");
        String version = request("VERSION", null);
        require(version.startsWith("ClamAV 1.5.5/"), "SCANNER_VERSION_UNEXPECTED");
        var image = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", image);
        byte[] png = image.toByteArray();
        var scanner = new ClamAvEvidenceScreening("127.0.0.1", 3310, 5000);
        require("image/png".equals(scanner.inspect(png, "image/png")), "PRODUCTION_ADAPTER_CLEAN_SCAN_FAILED");

        // Harmless standard antivirus test marker, assembled only in container memory.
        byte[] marker = ("X5O!P%@AP[4" + "\\PZX54(P^)7CC)7}" + "$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!" + "$H+H*")
                .getBytes(StandardCharsets.US_ASCII);
        try {
            String verdict = request("INSTREAM", marker);
            require(verdict.startsWith("stream: ") && verdict.endsWith(" FOUND"), "LIVE_SCANNER_TEST_MARKER_NOT_DETECTED");
        } finally { Arrays.fill(marker, (byte) 0); }

        try {
            scanner.inspect(png, "text/html");
            throw new IllegalStateException("UNSUPPORTED_MIME_WAS_ACCEPTED");
        } catch (PrivateEvidenceScreening.Rejected expected) { /* Closed MIME policy. */ }
        try (var reserved = new ServerSocket()) {
            reserved.bind(new InetSocketAddress("127.0.0.1", 0));
            // A listener that never answers proves the production adapter's total deadline.
            var unavailable = new ClamAvEvidenceScreening("127.0.0.1", reserved.getLocalPort(), 100);
            long started = System.nanoTime();
            try {
                unavailable.inspect(png, "image/png");
                throw new IllegalStateException("UNRESPONSIVE_SCANNER_WAS_ACCEPTED");
            } catch (PrivateEvidenceScreening.Unavailable expected) {
                require(System.nanoTime() - started < 3_000_000_000L, "SCANNER_DEADLINE_NOT_BOUNDED");
            }
        }
        var result = new LinkedHashMap<String, Object>();
        result.put("status", "passed"); result.put("checkedAt", Instant.now().toString());
        result.put("scope", "LIVE_SCANNER_COMPONENT_NOT_MERCHANT_UAT");
        result.put("engine", version); result.put("ping", true);
        result.put("productionAdapterCleanPng", true); result.put("liveTestMarkerDetected", true);
        result.put("unsupportedMimeDenied", true); result.put("unresponsiveScannerDenied", true);
        result.put("awsOrDatabaseAccess", false);
        System.out.println(tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(result));
    }
}
