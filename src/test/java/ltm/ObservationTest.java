package ltm;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static ltm.ClassFixture.*;
import static ltm.Check.*;
import static ltm.Federation.*;
import static ltm.Reject.need;

/**
 * Separate loopback TLS origin for a simulated Wi-Fi operator. The only endpoint added
 * here is a test double, not a service installed at the university. It has its own Auth
 * and never receives a student name, a login token from the ledger or the QR.
 */
public final class ObservationTest {
    private static final String SID="AP18", PATH="/wifi/observe";
    static final class Provider implements Host.Api {
        final ClassFixture fixture;
        final Auth machines;
        final AtomicInteger calls=new AtomicInteger();
        Provider(ClassFixture fixture) {
            this.fixture=fixture;
            machines=new Auth(fixture.t);
        }
        public Map<String,String> call(String token,String method,String path,Map<String,String> f) {
            need(path.equals(PATH)&&method.equals("POST"),404);
            need(machines.require(token).id().equals("lookup"),403);
            need(f.keySet().equals(Set.of("cert","nonce")),400);
            need(f.values().stream().allMatch(s->s.matches("[A-Za-z0-9_-]{43}")),400);
            calls.incrementAndGet();
            var seen=fixture.associations.get(f.get("cert"));
            if(seen==null)return Map.of("status","UNKNOWN");
            boolean damaged=seen.area().equals("DAMAGED");
            if(damaged)seen=new Seen(seen.cert(),AREA,seen.at());
            var v=fixture.observe(f.get("nonce"),seen);
            // The application must check the signature, not just trust an HTTP 200.
            if(damaged)v.signature()[0]^=1;
            String ap=v.area();
            var reply=new HashMap<>(Map.of("cert",v.cert(),"ap",ap,"observed",""+v.observed(),"signature",enc(v.signature())));
            if(v.fix()!=null){
                reply.put("fix",v.fix());
                reply.put("fixSignature",enc(v.fixSignature()));
            }
            return reply;
        }
    }
    private static Client connect(Host h)throws Exception {
        return new Client("127.0.0.1",h.http(),h.port(),h.certificate());
    }
    public static void main(String[] args)throws Exception {
        try(var f=new ClassFixture(7)) {
            Provider network=new Provider(f);
            var serviceKey=key();
            String localPassword=UUID.randomUUID().toString();
            network.machines.enroll("lookup",false,"LAB",localPassword,serviceKey.getPublic());
            String qr=f.open(SID,List.of("SV1","SV2","SV3","SV4","SV5","SV6","SV7"));
            var answers=new HashMap<String,Map<String,String>>();
            for(int i=1;i<=7;i++) {
                String id="SV"+i;
                f.record(id,SID,qr);
                answers.put(id,f.signUse(id,f.probe(id,SID)));
            }
            f.api.coverage("OVERLAP",Set.of(AREA,"A302"));
            f.associate("SV1",AREA,f.t.now);
            f.associate("SV2","B204",f.t.now);
            f.associate("SV3","OVERLAP",f.t.now);
            f.associate("SV4",AREA,f.t.now-1);
            f.associate("SV5","DAMAGED",f.t.now);
            f.associate("SV7",AREA,f.t.now);
            try(var https=new Host(f.book,network.machines,f.dir,network)) {
                var c=connect(https);
                expect("provider requires its own service identity",401,()->c.post(PATH));
                c.login("lookup",localPassword,serviceKey.getPrivate());
                expect("provider refuses an extra student field",400,()->c.post(PATH,"cert",f.phones.get("SV1").cert(),
                    "nonce",answers.get("SV1").get("nonce"),"user","SV1"));
                f.source=new SignedWifiClient(c);
                check("valid TLS observation plus signature",f.confirm("SV1",SID,answers.get("SV1")).equals("SUPPORTED"));
                String[] reasons={"outside","overlap","before receipt","signature invalid","unknown"};
                for(int i=2;i<=6;i++) {
                    String id="SV"+i;
                    check(reasons[i-2]+" signal over HTTPS is inconclusive",f.confirm(id,SID,answers.get(id)).equals("WAIT_NETWORK"));
                }
                check("one real POST per eligible proof",network.calls.get()==6);
                var before=ReplayTest.snapshot(f,SID);
                f.t.now+=1000;
                for(String id:List.of("SV3","SV4","SV5","SV6")) {
                    f.associate(id,AREA,f.t.now);
                    check("fresh observation resolves "+id,f.confirm(id,SID,answers.get(id)).equals("SUPPORTED"));
                }
                c.logout();
                check("lost service session does not accept SV7",f.confirm("SV7",SID,answers.get("SV7")).equals("WAIT_NETWORK"));
                c.login("lookup",localPassword,serviceKey.getPrivate());
                check("fresh service session resolves SV7",f.confirm("SV7",SID,answers.get("SV7")).equals("SUPPORTED"));
                f.teach(SID,"close",Map.of());
                check("only one outside device remains",ReplayTest.queue(f,SID).equals(Set.of("SV2")));
                expect("must resolve SV2",409,()->f.finish(SID));
                f.decide(SID,"SV2","ABSENT","Teacher verified absence in this scenario");
                f.finish(SID);
                var after=ReplayTest.snapshot(f,SID);
                check("seven initial times retained",after.size()==7&&after.entrySet().stream()
                    .allMatch(e->before.get(e.getKey())[2].equals(e.getValue()[2])));
                check("one targeted decision, no changed student",after.entrySet().stream()
                    .allMatch(e->e.getValue()[3].equals(e.getKey().equals("SV2")?"ABSENT":"SUPPORTED")));
                check("11 accepted service requests, no biometric or name in body",network.calls.get()==11);
            }
        }
        System.out.println("PASS observations "+count);
    }
}
