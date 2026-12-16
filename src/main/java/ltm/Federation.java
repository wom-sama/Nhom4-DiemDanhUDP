package ltm;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.interfaces.ECPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;
import java.util.function.LongSupplier;
import static ltm.Reject.need;

/**
 * Synthetic identity provider adapter. Not a replacement for OIDC.
 * The authority private key belongs exclusively to the test driver, never to the server.
 */
final class Federation {
    private final Auth auth;
    private final Book book;
    private final PublicKey issuer;
    private final LongSupplier clock;
    Federation(Auth auth,Book book,PublicKey issuer,LongSupplier clock){
        this.auth=auth;this.book=book;this.issuer=issuer;this.clock=clock;
    }
    static String enc(byte[] data){return Base64.getUrlEncoder().withoutPadding().encodeToString(data);}
    static byte[] dec(String s){
        try{byte[] raw=Base64.getUrlDecoder().decode(s);need(enc(raw).equals(s),400);return raw;}
        catch(IllegalArgumentException e){throw new Reject(400);}
    }
    static byte[] bytes(String s){return s.getBytes(StandardCharsets.UTF_8);}
    static byte[] sign(PrivateKey key,byte[] input){
        try{
            var s=Signature.getInstance("SHA256withECDSAinP1363Format");
            s.initSign(key);s.update(input);return s.sign();
        }catch(GeneralSecurityException e){throw new IllegalStateException(e);}
    }
    static boolean verify(PublicKey pk,byte[] input,byte[] sig){
        if(sig.length!=64)return false;
        try{
            var v=Signature.getInstance("SHA256withECDSAinP1363Format");
            v.initVerify(pk);v.update(input);return v.verify(sig);
        }catch(GeneralSecurityException e){return false;}
    }
    private static String canonical(String id,String nonce,String action,String expiry,String key){
        return String.join("\n","G4-IDENTITY-v1","local-directory","ltm-campus",id,nonce,action,expiry,key);
    }
    // Test fixture modelling two independent signers and an out-of-band decision to allow MOVE.
    static Map<String,String> assertion(String id,String nonce,String action,long expiry,KeyPair holder,PrivateKey authority){
        String key=enc(holder.getPublic().getEncoded()),exp=""+expiry;
        String body=canonical(id,nonce,action,exp,key);
        return Map.of("user",id,"nonce",nonce,"action",action,"expiry",exp,"key",key,
                "issuer",enc(sign(authority,bytes("issuer\n"+body))),
                "holder",enc(sign(holder.getPrivate(),bytes("holder\n"+body))));
    }
    String login(Map<String,String> f){
        need(f.keySet().equals(Set.of("user","nonce","action","expiry","key","issuer","holder")),400);
        String id=f.get("user"),nonce=f.get("nonce"),action=f.get("action"),exp=f.get("expiry"),key=f.get("key");
        need(id.matches("[A-Za-z][A-Za-z0-9.]{1,23}")&&nonce.matches("[A-Za-z0-9_-]{43}")&&
            Set.of("LOGIN","MOVE").contains(action)&&exp.matches("[0-9]{13}")&&key.length()<=160,400);
        String body=canonical(id,nonce,action,exp,key);
        need(verify(issuer,bytes("issuer\n"+body),dec(f.get("issuer"))),401);
        try{
            var pk=(ECPublicKey)KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(dec(key)));
            need(pk.getParams().getCurve().equals(((ECPublicKey)issuer).getParams().getCurve())&&
                enc(pk.getEncoded()).equals(key)&&verify(pk,bytes("holder\n"+body),dec(f.get("holder"))),401);
            synchronized(book){
                long now=clock.getAsLong(),expires=Long.parseLong(exp);
                need(expires>now&&expires<=now+30_000,401);
                return auth.federated(id,nonce,pk,action.equals("MOVE"),()->book.retire(id));
            }
        }catch(GeneralSecurityException e){throw new Reject(401);}
    }
}
