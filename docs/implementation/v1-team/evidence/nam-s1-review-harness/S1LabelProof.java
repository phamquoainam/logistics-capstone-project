import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import com.google.zxing.*;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;

class S1LabelProof {
    public static void main(String[] args) throws Exception {
        Path file=Path.of(args[0]).toAbsolutePath().normalize();
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(file)||Files.size(file)>12*1024*1024)throw new IllegalStateException("OWNED_BOUNDED_LABEL_REQUIRED");
        var decoded=new LinkedHashSet<String>();
        try(var pdf=Loader.loadPDF(file.toFile())){
            if(pdf.getNumberOfPages()!=2)throw new IllegalStateException("EXACT_TWO_LABEL_PAGES_REQUIRED");
            String text=new PDFTextStripper().getText(pdf);
            if(!text.contains("UNPAID")||!text.contains("LOCAL/TEST SIMULATION"))throw new IllegalStateException("UNPAID_LOCAL_TEST_POLICY_REQUIRED");
            var renderer=new PDFRenderer(pdf);
            for(int i=0;i<2;i++){
                var bitmap=new BinaryBitmap(new HybridBinarizer(new BufferedImageLuminanceSource(renderer.renderImageWithDPI(i,300))));
                String code=new MultiFormatReader().decode(bitmap,Map.of(DecodeHintType.POSSIBLE_FORMATS,List.of(BarcodeFormat.CODE_128),DecodeHintType.TRY_HARDER,true)).getText();
                if(!code.matches("AP-P-[a-f0-9]{32}")||!decoded.add(code))throw new IllegalStateException("CANONICAL_DISTINCT_PARCEL_BARCODES_REQUIRED");
            }
        }
        var result=new LinkedHashMap<String,Object>();
        result.put("file",file.getFileName().toString());result.put("sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file))));
        result.put("pages",2);result.put("barcodes",decoded);result.put("unpaid",true);result.put("simulation",true);
        System.out.println("S1_LABEL_PROOF="+tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(result));
    }
}
