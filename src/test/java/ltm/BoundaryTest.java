package ltm;

import java.util.*;
import java.util.concurrent.*;
import static ltm.ClassFixture.*;
import static ltm.Check.*;

public final class BoundaryTest {
    static final String SID="LTM09",A="SV1",B="SV2",C="SV3",D="SV4",E="SV5";
    public static void main(String[] args)throws Exception{
        try(var l=new ClassFixture(5)){
            String qr=l.open(SID,List.of(A,B,C,D,E));
            for(String id:List.of(A,B,C,D,E)){l.record(id,SID,qr);l.associate(id,AREA,l.t.now);}
            var pa=l.signUse(A,l.probe(A,SID));
            var pb=l.signUse(B,l.probe(B,SID));
            l.api.coverage("SHARED",Set.of(AREA,"A302"));
            l.associate(A,"SHARED",l.t.now);
            check("known overlapping coverage is inconclusive",l.confirm(A,SID,pa).equals("WAIT_NETWORK"));
            l.associate(A,"UNKNOWN",l.t.now);
            check("unmapped AP ignored",l.confirm(A,SID,pa).equals("WAIT_NETWORK"));
            l.api.coverage("A301B",Set.of(AREA));
            l.associate(A,"A301B",l.t.now);
            check("moving to a mapped AP allows self-resolution",l.confirm(A,SID,pa).equals("SUPPORTED"));
            var source=l.source;
            l.source=(cert,nonce)->{
                try{Thread.sleep(5000);}
                catch(InterruptedException ignored){Thread.currentThread().interrupt();}
                return null;
            };
            long start=System.nanoTime();
            check("slow data source has a bounded wait",l.confirm(B,SID,pb).equals("WAIT_NETWORK")&&
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start)<2500);
            l.source=(cert,nonce)->{throw new IllegalStateException("network unavailable");};
            check("lookup failure keeps receipt",l.confirm(B,SID,pb).equals("WAIT_NETWORK")&&
                !l.get(B,SID,"me").get("at").equals("0"));
            l.source=source;
            check("retry signed response before expiration",l.confirm(B,SID,pb).equals("SUPPORTED"));
            var pc=l.probe(C,SID);
            var replacement=key();
            var invalidated=signUse(C,pc,replacement.getPrivate());
            expect("different per-use key after simulated OS invalidation cannot self-enroll",403,()->l.confirm(C,SID,invalidated));
            var nextLogin=key();var newCert=Federation.enc(Wire.random(32));
            expect("trusted rebind requires a changed login credential",409,()->l.api.rebind(l.tokens.get(C),replacement.getPublic(),newCert));
            l.login(C,nextLogin,true);
            expect("old device association is unusable after MOVE",403,()->l.probe(C,SID));
            expect("no duplicate network certificate across accounts",409,()->l.api.rebind(l.tokens.get(C),
                    replacement.getPublic(),l.phones.get(A).cert()));
            l.api.rebind(l.tokens.get(C),replacement.getPublic(),newCert);
            var again=l.probe(C,SID);
            check("fresh nonce after trusted rebinding",!again.get("nonce").equals(pc.get("nonce")));
            expect("old per-use key rejected after rebind",403,()->l.confirm(C,SID,l.signUse(C,again)));
            var proof=signUse(C,again,replacement.getPrivate());
            check("old network evidence does not migrate",l.confirm(C,SID,proof).equals("WAIT_NETWORK"));
            l.associations.put(newCert,new Seen(newCert,AREA,l.t.now));
            check("new association alone cannot confirm a replacement",l.confirm(C,SID,proof).equals("WAIT_NETWORK"));
            l.fixes.put(newCert,location("F3",600,500,100,l.t.now));
            check("new binding needs both factors",l.confirm(C,SID,proof).equals("SUPPORTED"));
            var d=l.signUse(D,l.probe(D,SID));
            var e=l.signUse(E,l.probe(E,SID));
            // D and E are indistinguishable here. One is legitimate, the other is an
            // impostor on an already shared device at a known ambiguous AP.
            l.associate(D,"SHARED",l.t.now);l.associate(E,"SHARED",l.t.now);
            check("honest user in overlapping coverage is also held",l.confirm(D,SID,d).equals("WAIT_NETWORK"));
            check("shared biometric cannot override overlap",l.confirm(E,SID,e).equals("WAIT_NETWORK"));
            l.teach(SID,"close",Map.of());
            check("only ambiguous pair needs manual help",l.get(GV,SID,"exceptions").get("ids").equals("SV4,SV5"));
            expect("owner still has to resolve the two rows",409,()->l.finish(SID));
            l.decide(SID,D,"DIRECT","Teacher checked student");
            l.decide(SID,E,"ABSENT","Teacher checked visitor");
            l.finish(SID);
        }
        System.out.println("PASS boundary "+count);
    }
}
