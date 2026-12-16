package ltm;
import java.security.*;
import java.util.*;
import static ltm.Federation.*;
import static ltm.Reject.need;

/**
 * Simulated independent, provisioned reader. No NFC radio, student card, ID image,
 * location sensor or biometric is read in this lab.
 */
final class CardDesk {
    private final Map<PublicKey,String> directory=new HashMap<>();
    private final PrivateKey stationKey;
    CardDesk(PrivateKey key){stationKey=key;}
    void register(String id,PublicKey key){need(directory.putIfAbsent(key,id)==null,409);}
    static byte[] context(String sid,String room,String nonce,String roomSig){
        return bytes(String.join("\n","G4-CARD-v1",sid,room,nonce,roomSig));
    }
    static byte[] message(String owner,byte[] binding){
        return bytes("G4-READER-v1\n"+owner+"\n"+enc(binding));
    }
    String tap(PublicKey card,byte[] context,byte[] signature){
        String owner=directory.get(card);
        need(owner!=null&&verify(card,context,signature),403);
        return enc(sign(stationKey,message(owner,context)));
    }
}
