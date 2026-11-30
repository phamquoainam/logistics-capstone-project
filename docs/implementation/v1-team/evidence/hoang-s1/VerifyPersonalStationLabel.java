import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import com.google.zxing.*;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;

/** Read-only validation of the PDF actually downloaded by the matching Personal browser journey.
 * Run with the repository's already resolved PDFBox3/ZXing dependencies; no network or DB access. */
class VerifyPersonalStationLabel {
    private static void require(boolean valid,String code){if(!valid)throw new IllegalStateException(code);}
    public static void main(String[] args)throws Exception{
        require(args.length==4,"PDF_SHIPMENT_TWO_BARCODES_REQUIRED");
        require(args[1].matches("AP-SIM-[a-f0-9]{32}"),"CANONICAL_SHIPMENT_CODE_REQUIRED");
        var expected=new HashSet<String>();
        for(int n=2;n<4;n++)require(args[n].matches("AP-P-[a-f0-9]{32}")&&expected.add(args[n]),"TWO_DISTINCT_PARCELS_REQUIRED");
        Path path=Path.of(args[0]);require(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)&&!Files.isSymbolicLink(path),"REGULAR_DOWNLOADED_PDF_REQUIRED");
        byte[] bytes=Files.readAllBytes(path);require(bytes.length>5&&bytes.length<=12*1024*1024,"PDF_SIZE_REQUIRED");
        Set<String> observed=new HashSet<>();
        try(var pdf=Loader.loadPDF(bytes)){
            require(pdf.getNumberOfPages()==2,"TWO_LABEL_PAGES_REQUIRED");
            String text=new PDFTextStripper().getText(pdf);require(text.contains(args[1])&&text.contains("UNPAID")&&text.contains("LOCAL/TEST SIMULATION"),"SHIPMENT_PAYMENT_POLICY_BINDING_REQUIRED");
            var renderer=new PDFRenderer(pdf);
            for(int page=0;page<2;page++){
                var box=pdf.getPage(page).getMediaBox();require(Math.abs(box.getWidth()-100*72/25.4)<0.1&&Math.abs(box.getHeight()-150*72/25.4)<0.1,"LABEL_MEDIA_REQUIRED");
                var bitmap=new BinaryBitmap(new HybridBinarizer(new BufferedImageLuminanceSource(renderer.renderImageWithDPI(page,300))));
                String code=new MultiFormatReader().decode(bitmap,Map.of(DecodeHintType.POSSIBLE_FORMATS,List.of(BarcodeFormat.CODE_128),DecodeHintType.TRY_HARDER,true)).getText();
                require(expected.contains(code)&&observed.add(code),"EXACT_DOWNLOADED_PARCEL_BARCODE_REQUIRED");
            }
            require(expected.equals(observed),"EXACT_TWO_PARCEL_SET_REQUIRED");
        }
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        System.out.println("{\"status\":\"PASS\",\"pages\":2,\"decodedCode128\":2,\"mediaMm\":\"100x150\",\"shipmentAndParcelBinding\":true,\"unpaidAndSimulation\":true,\"sha256\":\""+hash+"\"}");
    }
}
