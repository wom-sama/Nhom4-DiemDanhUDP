package ltm;

import com.google.zxing.ReaderException;
import java.util.Base64;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

/** Reproducible public test payloads only. Never use this generator for an actual session. */
public final class ProjectionTest {
    public static void main(String[] args) throws Exception {
        String[] ids = {"LTM10","LTM10","LTM10","LTM10","LTM04","J401","ABC","LS12345678901234"};
        Random samples = new Random(417029L);
        var failed = new TreeMap<String,Integer>();
        int mismatch = 0;
        byte[] data = new byte[16];
        for (int i=0; i<4096; i++) {
            samples.nextBytes(data);
            String sid = ids[i % ids.length];
            String qr = "LTM4|"+sid+"|"+Base64.getUrlEncoder().withoutPadding().encodeToString(data);
            try {
                String scanned = Projection.roundtrip(Map.of("qr",qr, "sid",sid, "code","0001"));
                if (!scanned.equals(qr)) mismatch++;
            } catch (ReaderException ex) {
                String error = sid+"/"+ex.getClass().getSimpleName();
                if (!failed.containsKey(error)) System.out.println("first "+error+" at i="+i+" payload="+qr);
                failed.merge(error,1,Integer::sum);
            }
        }
        System.out.println("input=4096 mismatched="+mismatch+" errors="+failed);
        if (!failed.isEmpty() || mismatch!=0) throw new AssertionError("every pristine QR raster must decode correctly");
        System.out.println("PASS 4096 pristine QR rasters");
    }
}
