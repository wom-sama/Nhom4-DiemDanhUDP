package ltm;

import java.util.*;
import static ltm.ClassFixture.*;
import static ltm.Check.*;

/** New evidence is mandatory even for an AP that maps to one room. */
public final class ZoneTest {
    static final String SID="ZONE01", USER="SV1";

    static void singleApIsNotEnough() throws Exception {
        try (var f=new ClassFixture(1)) {
            f.record(USER,SID,f.open(SID,List.of(USER)));
            f.associate(USER,AREA,f.t.now);
            String cert=f.phones.get(USER).cert();
            // Old, valid signed AP association. No independent position.
            f.source=(id,n)->stamp(n,f.associations.get(cert),f.network.getPrivate());
            var answer=f.confirm(USER,SID,f.signUse(USER,f.probe(USER,SID)));
            check("a correct AP signature alone must wait, got "+answer,"WAIT_NETWORK".equals(answer));
            check("missing location preserves receipt",ReplayTest.queue(f,SID).equals(Set.of(USER)));
        }
    }

    static String position(long at,int x,int y,int radius) {
        return "F3,"+x+","+y+","+radius+","+at+",R1,R2,R3";
    }
    // Literal format from the network specification. No expected verdict is given to the app.
    static Classroom.Stamp signed(Classroom.Stamp ap,String nonce,String body,java.security.PrivateKey key) {
        var msg=String.join("\n","N4-LOC-1",nonce,ap.cert(),ap.area(),""+ap.observed(),body);
        return new Classroom.Stamp(ap.cert(),ap.area(),ap.observed(),ap.signature(),body,
                Federation.sign(key,Federation.bytes(msg)));
    }
    static void one(String name,java.util.function.LongFunction<String> sample,String expected)throws Exception{
        try(var f=new ClassFixture(1)) {
            f.record(USER,SID,f.open(SID,List.of(USER)));
            long start=f.t.now;f.t.now+=5_100;
            f.associate(USER,AREA,f.t.now);
            String cert=f.phones.get(USER).cert();
            var proof=f.signUse(USER,f.probe(USER,SID));
            f.source=(id,n)->signed(stamp(n,f.associations.get(cert),f.network.getPrivate()),n,
                sample.apply(f.t.now),f.locator.getPrivate());
            String result=f.confirm(USER,SID,proof);
            check(name+" -> "+result,expected.equals(result));
            var state=f.get(USER,SID,"detail");
            check(name+" correct receipt and status",state.get("at").equals(""+start)
                &&state.get("decision").equals(expected.equals("WAIT_NETWORK")?"UNCHECKED":expected));
            boolean conflict=expected.equals("PENDING");
            check(name+" conflict flag",!state.get("conflictAt").equals("0")==conflict);
            if(conflict) {
                expect("new nonce cannot erase a conflict",409,()->f.probe(USER,SID));
                f.teach(SID,"close",Map.of());
                expect("do not finalize a location conflict",409,()->f.finish(SID));
                expect("cannot batch the conflicting record",409,()->f.teach(SID,"batch",Map.of(
                    "version",f.version(SID),"confirm",SID,"direct",USER,"manual","","absent","","reason","Check")));
                f.decide(SID,USER,"DIRECT","Teacher checked this individual");
                f.finish(SID);
                check("manual correction preserves hour",f.get(USER,SID,"detail").get("at").equals(""+start));
            }
        }
    }
    static void geometry()throws Exception{
        // Classroom spans x=0..1200 and y=0..1000 cm on floor F3, not just the AP group label.
        one("mislabelled AP, disk outside",t->position(t,1450,500,100),"PENDING");
        one("center inside",t->position(t,600,500,100),"SUPPORTED");
        one("touch inside boundary",t->position(t,1100,500,100),"WAIT_NETWORK");
        one("one cm inside",t->position(t,1099,500,100),"SUPPORTED");
        one("touch outside boundary",t->position(t,1300,500,100),"WAIT_NETWORK");
        one("hallway overlaps room",t->position(t,1240,500,100),"WAIT_NETWORK");
        one("outside near corner",t->position(t,1280,1080,100),"PENDING");
        one("corner overlap at 3-4-5",t->position(t,1260,1080,100),"WAIT_NETWORK");
        one("no error estimate",t->position(t,610,510,0),"WAIT_NETWORK");
        one("newest acceptable",t->position(t-5000,600,500,100),"SUPPORTED");
        one("stale by one ms",t->position(t-5001,600,500,100),"WAIT_NETWORK");
        one("clock in future",t->position(t+1,600,500,100),"WAIT_NETWORK");
        one("other floor",t->position(t,600,500,100).replace("F3","F2"),"WAIT_NETWORK");
        one("same anchor repeated",t->position(t,600,500,100).replace("R3","R1"),"WAIT_NETWORK");
        one("not in survey",t->position(t,600,500,100).replace("R2","R8"),"WAIT_NETWORK");
        one("only two anchors",t->position(t,600,500,100).replace(",R3",""),"WAIT_NETWORK");
        one("large coordinate",t->position(t,600,500,100).replace("600","9999999999999999999"),"WAIT_NETWORK");
        one("unparseable",t->"not a point","WAIT_NETWORK");
    }
    static void signedClaims()throws Exception {
        try(var f=new ClassFixture(2)){
            f.record(USER,SID,f.open(SID,List.of(USER)));
            long at=f.t.now;f.t.now+=50;f.associate(USER,AREA,f.t.now);
            var p=f.probe(USER,SID);var proof=f.signUse(USER,p);
            var phone=f.phones.get(USER);
            var ap=stamp(p.get("nonce"),f.associations.get(phone.cert()),f.network.getPrivate());
            var other=stamp(p.get("nonce"),new Seen(f.phones.get("SV2").cert(),AREA,f.t.now),f.network.getPrivate());
            var key=f.locator.getPrivate();
            String fix=position(f.t.now,600,500,100);
            var ok=signed(ap,p.get("nonce"),fix,key);
            var mint=signed(other,p.get("nonce"),fix,key);
            var modified=new Classroom.Stamp(ap.cert(),ap.area(),ap.observed(),ap.signature(),
                position(f.t.now,650,500,100),ok.fixSignature());
            var borrowed=new Classroom.Stamp(ap.cert(),ap.area(),ap.observed(),ap.signature(),fix,mint.fixSignature());
            for(var bad:List.of(modified,borrowed,signed(ap,"other nonce",fix,key),
                signed(ap,p.get("nonce"),fix,f.network.getPrivate()),signed(ap,p.get("nonce"),position(at-1,600,500,80),key))){
                f.source=(c,n)->bad;
                check("altered, borrowed, replayed, wrong signer or before receipt",f.confirm(USER,SID,proof).equals("WAIT_NETWORK"));
            }
            var fake=new HashMap<>(proof);fake.put("fix",fix);
            expect("student cannot declare their position",400,()->f.confirm(USER,SID,fake));
            f.source=(c,n)->ok;
            check("ambiguous result is retryable",f.confirm(USER,SID,proof).equals("SUPPORTED"));
            check("retry keeps original receipt",f.get(USER,SID,"detail").get("at").equals(""+at));
        }
    }

    static void studentGuidance()throws Exception{
        try(var f=new ClassFixture(1)){
            f.record(USER,SID,f.open(SID,List.of(USER)));
            var proof=f.signUse(USER,f.probe(USER,SID));
            var none=f.post(USER,SID,"confirm",proof);
            check("network missing: no blame or coordinates",none.equals(Map.of("decision","WAIT_NETWORK","action","WAIT_SOURCE")));
            f.associate(USER,AREA,f.t.now);
            String cert=f.phones.get(USER).cert();
            f.fixes.put(cert,position(f.t.now,1100,500,100));
            var edge=f.post(USER,SID,"confirm",proof);
            check("border allows a fresh measurement",edge.equals(Map.of("decision","WAIT_NETWORK","action","REMEASURE")));
            f.fixes.put(cert,position(f.t.now,600,500,500));
            var broad=f.post(USER,SID,"confirm",proof);
            check("no seat can fit this radius",broad.equals(Map.of("decision","WAIT_NETWORK","action","WAIT_SOURCE")));
            f.fixes.put(cert,position(f.t.now,600,500,100));
            check("better precision can resolve it",f.confirm(USER,SID,proof).equals("SUPPORTED"));
        }
    }

    static void mixedQueue()throws Exception{
        try(var f=new ClassFixture(4)){
            var qr=f.open(SID,List.of("SV1","SV2","SV3","SV4"));
            for(int i=1;i<=3;i++){
                String id="SV"+i;
                f.record(id,SID,qr);
                f.associate(id,AREA,f.t.now);
                f.fixes.put(f.phones.get(id).cert(),position(f.t.now,i==1?1450:i==2?1100:600,500,100));
                f.confirm(id,SID,f.signUse(id,f.probe(id,SID)));
            }
            f.teach(SID,"close",Map.of());
            var q=f.get(GV,SID,"exceptions");
            check("all blocking rows",Set.of(q.get("ids").split(",")).equals(Set.of("SV1","SV2","SV4")));
            check("one actual conflict",q.get("reviewIds").equals("SV1"));
            check("one technical wait",q.get("waitingCount").equals("1"));
            check("one missing receipt",q.get("missingCount").equals("1"));
            f.teach(SID,"retry",Map.of("version",q.get("version")));
            expect("no new check-in by retry",409,()->f.probe("SV4",SID));
            f.associate("SV2",AREA,f.t.now);
            check("border recovers",f.confirm("SV2",SID,f.signUse("SV2",f.probe("SV2",SID))).equals("SUPPORTED"));
            q=f.get(GV,SID,"exceptions");
            check("no silent clear",q.get("reviewIds").equals("SV1")&&q.get("waitingCount").equals("0")&&q.get("missingCount").equals("1"));
        }
    }

    // Uniform grid of 100 seat centres. Hypothetical error bounds, NOT real RF measurements.
    // The expected counts are calculated independently by counting eligible columns and rows.
    static void sensitivity()throws Exception{
        int[] radii={40,100,200,300,500};
        int[] expected={100,64,36,16,0};
        var csv=new StringBuilder("radius_cm,positions,supported,wait_network,individual_reviews,changed_times\n");
        var ids=java.util.stream.IntStream.rangeClosed(1,100).mapToObj(i->"SV"+i).toList();
        for(int k=0;k<radii.length;k++){
            try(var f=new ClassFixture(100)){
                String sid="GRID"+k;
                String code=f.open(sid,ids);
                int passed=0,changed=0;
                for(int i=0;i<100;i++){
                    String id=ids.get(i);
                    f.record(id,sid,code);
                    f.associate(id,AREA,f.t.now);
                    int x=60+120*(i%10),y=50+100*(i/10);
                    f.fixes.put(f.phones.get(id).cert(),position(f.t.now,x,y,radii[k]));
                    String decision=f.confirm(id,sid,f.signUse(id,f.probe(id,sid)));
                    if(decision.equals("SUPPORTED"))passed++;
                    else if(!decision.equals("WAIT_NETWORK"))throw new AssertionError("Invalid decision for grid seat");
                    if(!(""+f.t.now).equals(f.get(id,sid,"detail").get("at")))changed++;
                }
                f.teach(sid,"close",Map.of());
                var q=f.get(GV,sid,"exceptions");
                int wait=Integer.parseInt(q.get("waitingCount"));
                check("grid "+radii[k]+" cm matches the seat count",passed==expected[k]&&wait==100-passed);
                check("uncertainty alone never creates a call",q.get("reviewIds").isEmpty()&&changed==0);
                csv.append(radii[k]+",100,"+passed+","+wait+",0,"+changed+"\n");
            }
        }
        java.nio.file.Files.writeString(java.nio.file.Path.of("zone-grid.csv"),csv);
    }

    public static void main(String[] args)throws Exception {
        studentGuidance();
        singleApIsNotEnough();
        geometry();
        signedClaims();
        mixedQueue();
        sensitivity();
        System.out.println("PASS zone "+count);
    }
}
