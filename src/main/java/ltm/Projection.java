package ltm;
import com.google.zxing.*;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import com.google.zxing.qrcode.QRCodeWriter;
import java.util.Map;

/** Only the public scan payload enters the bitmap. The four-digit alternative is printed separately. */
final class Projection {
    static String roundtrip(Map<String,String> projection)throws Exception{
        var image=new QRCodeWriter().encode(projection.get("qr"),BarcodeFormat.QR_CODE,384,384);
        int size=image.getWidth();
        int[] rgb=new int[size*size];
        for(int y=0;y<size;y++)for(int x=0;x<size;x++)rgb[y*size+x]=image.get(x,y)?0:0xffffff;
        var source=new RGBLuminanceSource(size,size,rgb);
        // Exact upright monochrome output of QRCodeWriter, never a frame from a camera.
        var bitmap=new BinaryBitmap(new HybridBinarizer(source));
        return new QRCodeReader().decode(bitmap,Map.of(DecodeHintType.PURE_BARCODE,Boolean.TRUE)).getText();
    }
}
