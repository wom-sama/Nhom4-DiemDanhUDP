package ltm;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Protocol v2. Big endian. Each direction uses its own random 256-bit key from HTTPS. */
final class Wire {
    static final int REQUEST=62, REPLY=71;
    static final int RECORDED=1, ALREADY_RECORDED=2, CLOSED=3, TICKET_EXPIRED=4;
    private static final SecureRandom RNG=new SecureRandom();

    static final class Msg {
        final byte[] tid,rid;
        final int status;
        final long at;
        Msg(byte[] t,byte[] r,int s,long a){tid=t;rid=r;status=s;at=a;}
    }
    static byte[] random(int n){
        byte[] b=new byte[n]; RNG.nextBytes(b); return b;
    }
    private static Cipher cipher(byte[] key,byte[] header,int mode) throws GeneralSecurityException {
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,header,18,12));
        c.updateAAD(header,0,30);
        return c;
    }
    // Retransmit the original byte array. Never re-encrypt under an old IV.
    static byte[] seal(byte[] key,byte[] tid,byte[] rid,int status,long at) {
        if(key.length!=32||tid.length!=16||rid.length!=16)throw new IllegalArgumentException("field size");
        int kind=status==0?1:2;
        ByteBuffer result=ByteBuffer.allocate(kind==1?REQUEST:REPLY);
        result.put((byte)2).put((byte)kind).put(tid).put(random(12));
        byte[] body=kind==1?rid:ByteBuffer.allocate(25).put(rid).put((byte)status).putLong(at).array();
        try {
            result.put(cipher(key,result.array(),Cipher.ENCRYPT_MODE).doFinal(body));
            return result.array();
        }catch(GeneralSecurityException e){throw new IllegalStateException("AES-GCM unavailable",e);}
    }
    static Msg open(byte[] key,byte[] packet,int kind) {
        if((kind!=1&&kind!=2)||packet.length!=(kind==1?REQUEST:REPLY)||packet[0]!=2||packet[1]!=kind)return null;
        try {
            ByteBuffer body=ByteBuffer.wrap(cipher(key,packet,Cipher.DECRYPT_MODE).doFinal(packet,30,packet.length-30));
            byte[] rid=new byte[16];body.get(rid);
            int status=kind==1?0:body.get()&255;
            long at=kind==1?0:body.getLong();
            if(kind==2 && (status<1 || status>4 || (status<=2?at<=0:at!=0)))return null;
            return new Msg(Arrays.copyOfRange(packet,2,18),rid,status,at);
        }catch(GeneralSecurityException e){return null;}
    }
}
