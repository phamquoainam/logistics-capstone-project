import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.NotFoundException;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.rendering.PDFRenderer;

public final class PrepareCode128CameraProbe {
    private static final int RENDER_DPI = 600;
    private static final int BARCODE_WIDTH_PX = 960;

    private static String sha256(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }

    private static String decode(BufferedImage image) throws Exception {
        var bitmap = new BinaryBitmap(new HybridBinarizer(new BufferedImageLuminanceSource(image)));
        return new MultiFormatReader().decode(bitmap, Map.of(
            DecodeHintType.POSSIBLE_FORMATS, List.of(BarcodeFormat.CODE_128),
            DecodeHintType.TRY_HARDER, true)).getText();
    }

    private static BufferedImage verticalFrame(BufferedImage crop) {
        int height = Math.round((float) crop.getHeight() * BARCODE_WIDTH_PX / crop.getWidth());
        var image = new BufferedImage(640, 1280, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, image.getWidth(), image.getHeight());
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.translate(image.getWidth() / 2.0, image.getHeight() / 2.0);
            graphics.rotate(Math.PI / 2);
            graphics.drawImage(crop, -BARCODE_WIDTH_PX / 2, -height / 2, BARCODE_WIDTH_PX, height, null);
        } finally {
            graphics.dispose();
        }
        return image;
    }

    // Analyze the center line of a supplied camera crop. This measures that
    // image only; a preview crop and a captured analyzer image are distinct.
    private static void inspectFrame(String[] args) throws Exception {
        if (args.length != 5 || !List.of("vertical", "horizontal").contains(args[4])) {
            throw new IllegalArgumentException("REQUIRE_FRAME_SHA_PARCEL_AND_AXIS");
        }
        Path source = Path.of(args[1]);
        if (!args[2].matches("[0-9a-f]{64}") || Files.size(source) > 16L * 1024 * 1024) {
            throw new IllegalArgumentException("INVALID_FRAME_BOUNDARY");
        }
        byte[] png = Files.readAllBytes(source);
        if (!sha256(png).equals(args[2])) throw new IllegalArgumentException("FRAME_SHA_MISMATCH");
        String expected = "AP-P-" + UUID.fromString(args[3]).toString().replace("-", "");

        BufferedImage image;
        var reader = ImageIO.getImageReadersByFormatName("PNG").next();
        try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(png))) {
            reader.setInput(stream, true, true);
            if ((long) reader.getWidth(0) * reader.getHeight(0) > 8_000_000) {
                throw new IllegalArgumentException("FRAME_TOO_LARGE");
            }
            image = reader.read(0);
        } finally {
            reader.dispose();
        }

        boolean vertical = args[4].equals("vertical");
        int lineLength = vertical ? image.getHeight() : image.getWidth();
        int lineAt = (vertical ? image.getWidth() : image.getHeight()) / 2;
        int[] luminance = new int[lineLength];
        int low = 255, high = 0;
        for (int i = 0; i < lineLength; i++) {
            int rgb = image.getRGB(vertical ? lineAt : i, vertical ? i : lineAt);
            if ((rgb >>> 24) != 255) throw new IllegalArgumentException("FRAME_SAMPLE_MUST_BE_OPAQUE");
            luminance[i] = (299 * ((rgb >>> 16) & 255) + 587 * ((rgb >>> 8) & 255) + 114 * (rgb & 255)) / 1000;
            low = Math.min(low, luminance[i]);
            high = Math.max(high, luminance[i]);
        }

        int threshold = (low + high + 1) / 2;
        int firstDark = -1, lastDark = -1, transitions = 0;
        boolean previousDark = luminance[0] < threshold;
        for (int i = 0; i < lineLength; i++) {
            boolean dark = luminance[i] < threshold;
            if (dark) {
                if (firstDark < 0) firstDark = i;
                lastDark = i;
            }
            if (dark != previousDark) transitions++;
            previousDark = dark;
        }

        String decoded;
        try {
            decoded = decode(image).equals(expected) ? "EXACT" : "OTHER_CODE";
        } catch (NotFoundException missing) {
            decoded = "UNREADABLE";
        }
        System.out.printf("sha256=%s frame=%dx%d axis=%s lineAt=%d contrast=%d transitions=%d "
                + "leadingLightPx=%s trailingLightPx=%s code128=%s%n",
            args[2], image.getWidth(), image.getHeight(), args[4], lineAt, high - low, transitions,
            firstDark < 0 ? "unavailable" : firstDark,
            lastDark < 0 ? "unavailable" : lineLength - 1 - lastDark, decoded);
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("--inspect-frame")) {
            inspectFrame(args);
            return;
        }
        if (args.length != 5) throw new IllegalArgumentException("REQUIRE_PDF_SHA_TWO_PARCELS_AND_NEW_DIRECTORY");
        Path source = Path.of(args[0]), output = Path.of(args[4]);
        if (Files.exists(output)) throw new IllegalArgumentException("OUTPUT_MUST_BE_NEW");
        if (!args[1].matches("[0-9a-f]{64}") || Files.size(source) > 32L * 1024 * 1024)
            throw new IllegalArgumentException("INVALID_PDF_BOUNDARY");
        byte[] pdf = Files.readAllBytes(source);
        if (!sha256(pdf).equals(args[1])) throw new IllegalArgumentException("PDF_SHA_MISMATCH");
        var expected = List.of(UUID.fromString(args[2]), UUID.fromString(args[3])).stream()
            .map(id -> "AP-P-" + id.toString().replace("-", "")).toList();
        if (expected.get(0).equals(expected.get(1))) throw new IllegalArgumentException("EXACT_TWO_PARCELS_REQUIRED");

        var frames = new LinkedHashMap<String, BufferedImage>();
        try (var document = Loader.loadPDF(pdf)) {
            if (document.getNumberOfPages() < 2 || document.getNumberOfPages() > 32)
                throw new IllegalArgumentException("UNEXPECTED_LABEL_PAGE_COUNT");
            var renderer = new PDFRenderer(document);
            for (int i = 0; i < document.getNumberOfPages(); i++) {
                var page = document.getPage(i);
                var box = page.getMediaBox();
                if (page.getRotation() != 0 || Math.abs(box.getWidth() - 100 * 72 / 25.4) > 0.1
                      || Math.abs(box.getHeight() - 150 * 72 / 25.4) > 0.1)
                    throw new IllegalArgumentException("UNEXPECTED_LABEL_PAGE_GEOMETRY");
                var raster = renderer.renderImageWithDPI(i, RENDER_DPI);
                // PilotLabelRenderer at the tested revision. Retain left/right quiet zones;
                // select a strip of bars without nearby route or human-readable label text.
                double scale = RENDER_DPI / 72.0;
                var crop = raster.getSubimage((int) Math.floor(16 * scale), (int) Math.floor(151 * scale),
                    (int) Math.ceil((box.getWidth() - 32) * scale), (int) (30 * scale));
                String code = decode(crop);
                if (!expected.contains(code)) throw new IllegalArgumentException("LABEL_NOT_IN_COHORT");
                if (frames.containsKey(code)) continue;
                var ready = verticalFrame(crop);
                if (!decode(ready).equals(code)) throw new IllegalStateException("OUTPUT_DECODE_MISMATCH");
                frames.put(code, ready);
            }
        }
        if (frames.size() != expected.size()) throw new IllegalArgumentException("MISSING_EXPECTED_LABEL");
        Files.createDirectory(output);
        for (int n = 0; n < expected.size(); n++) {
            Path file = output.resolve("parcel-" + (n + 1) + "-vertical.png");
            if (!ImageIO.write(frames.get(expected.get(n)), "PNG", file.toFile())) throw new IOException("PNG_WRITER_REQUIRED");
            System.out.printf("parcel=%d analysisFixture=640x1280 barcodePx=%d sha256=%s%n",
                n + 1, BARCODE_WIDTH_PX, sha256(Files.readAllBytes(file)));
        }
    }
}