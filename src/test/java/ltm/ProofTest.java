package ltm;

import static ltm.ClassFixture.*;
import static ltm.Check.*;
import static ltm.Federation.*;
import java.util.*;
import java.util.concurrent.*;

public final class ProofTest {
    static final String ID="LTM04",A="SV1",B="SV2",C="SV3",D="SV4",E="SV5";
    static void access()throws Exception{
        try(var l=new ClassFixture(6)){
            l.add("GV02",true,"S5");
            String qr=l.open(ID,List.of(A,B,C,D,E));
            expect("absent receipt cannot become confirmed",409,()->l.probe(A,ID));
            expect("other teacher",403,()->l.get("GV02",ID,"exceptions"));
            expect("other roster",403,()->l.probe("SV6",ID));
            expect("a student cannot see another student",403,()->l.get(A,ID,"exceptions"));
            expect("teacher cannot self-confirm",403,()->l.probe(GV,ID));
            expect("legacy presence input refused",404,()->l.api.call(l.tokens.get(A),"POST","/campus/LTM04/nonce",Map.of()));
            expect("arbitrary creation outside calendar",403,()->l.api.call(l.tokens.get(GV),"POST","/sessions",Map.of()));
            var phone=l.phones.get(A);
            var alien=key();
            expect("a binding cannot be overwritten over existing enrollment",409,()->l.api.bind(A,alien.getPublic(),phone.use().getPublic(),phone.cert()));
            for(String id:List.of(A,B,C,D))l.record(id,ID,qr);
            var probe=l.probe(A,ID);
            var proof=l.signUse(A,probe);
            expect("login key is not the per-use key",403,()->l.confirm(A,ID,signUse(A,probe,phone.login().getPrivate())));
            expect("another phone cannot answer",403,()->l.confirm(A,ID,l.signUse(B,probe)));
            var fake=new HashMap<>(proof);fake.put("wifi",AREA);
            expect("client cannot assert Wi-Fi",400,()->l.confirm(A,ID,fake));
            check("no network observation leaves a receipt",l.confirm(A,ID,proof).equals("WAIT_NETWORK"));
            l.associate(A,"UNMAPPED",l.t.now); // Signed wrong room + later correction: ReviewTest.later.
            check("unknown access zone",l.confirm(A,ID,proof).equals("WAIT_NETWORK"));
            l.associations.put(phone.cert(),new Seen(l.phones.get(B).cert(),AREA,l.t.now));
            check("visitor's network credential cannot stand for the holder",l.confirm(A,ID,proof).equals("WAIT_NETWORK"));
            l.associate(A,AREA,l.t.now+1);
            check("no future events",l.confirm(A,ID,proof).equals("WAIT_NETWORK"));
            l.associate(A,AREA,l.t.now-1);
            check("no event older than the receipt",l.confirm(A,ID,proof).equals("WAIT_NETWORK"));
            l.associate(A,AREA,l.t.now);l.t.now+=5_001;
            check("a stale observation is ignored",l.confirm(A,ID,proof).equals("WAIT_NETWORK"));
            l.associate(A,AREA,l.t.now);
            var source=l.source;
            l.source=(cert,ch)->stamp(ch,l.associations.get(cert),alien.getPrivate());
            check("untrusted issuer refused",l.confirm(A,ID,proof).equals("WAIT_NETWORK"));
            l.source=(cert,ch)->source.read(cert,"another nonce");
            check("signed response must answer this query",l.confirm(A,ID,proof).equals("WAIT_NETWORK"));
            l.source=source;
            check("two matching signals admit only this row",l.confirm(A,ID,proof).equals("SUPPORTED"));
            expect("nonce consumed",403,()->l.confirm(A,ID,proof));
            expect("repeat cannot replace decision",409,()->l.probe(A,ID));
            var b1=l.signUse(B,l.probe(B,ID));
            l.t.now+=15_000;
            expect("expired exactly on TTL",403,()->l.confirm(B,ID,b1));
            var b2=l.signUse(B,l.probe(B,ID));
            l.associate(B,AREA,l.t.now);
            var token=l.tokens.get(B);
            l.login(B,l.phones.get(B).login(),false);
            expect("old token invalid",401,()->l.api.call(token,"POST","/sessions/"+ID+"/confirm",b2));
            expect("new login cannot use old probe",403,()->l.confirm(B,ID,b2));
            var b3=l.signUse(B,l.probe(B,ID));
            check("valid after login",l.confirm(B,ID,b3).equals("SUPPORTED"));
            var c1=l.signUse(C,l.probe(C,ID));
            var newPhone=key();
            l.login(C,newPhone,true);
            expect("moved key cannot inherit old signature",403,()->l.confirm(C,ID,c1));
            expect("moved key cannot bind itself",403,()->l.probe(C,ID));
            l.login(B,key(),true);
            check("device change demotes only that row","PENDING".equals(l.get(B,ID,"me").get("decision"))&&
                    "SUPPORTED".equals(l.get(A,ID,"me").get("decision")));
            l.teach(ID,"close",Map.of());
            check("personal exceptions",l.get(GV,ID,"exceptions").get("ids").equals("SV2,SV3,SV4,SV5"));
            expect("no proof after close by default",409,()->l.probe(D,ID));
            l.teach(ID,"retry",Map.of("version",l.version(ID)));
            expect("one recovery window",409,()->l.teach(ID,"retry",Map.of("version",l.version(ID))));
            expect("no new admission during retry",409,()->l.post(E,ID,"admit",Map.of("qr",qr)));
            expect("no new receipt during retry",409,()->l.probe(E,ID));
            var d1=l.signUse(D,l.probe(D,ID));
            l.associate(D,AREA,l.t.now);
            check("an existing receipt can be matched during retry",l.confirm(D,ID,d1).equals("SUPPORTED"));
            expect("cannot finalize unresolved exceptions",409,()->l.finish(ID));
            var old=l.version(ID);
            l.decide(ID,B,"DIRECT","Teacher checked");
            expect("stale version",409,()->l.teach(ID,"review",Map.of("student",C,"decision","ABSENT","pin","","reason","Checked","version",old,"seen","no")));
            l.decide(ID,C,"ABSENT","Identity mismatch confirmed in test");
            l.decide(ID,E,"MANUAL","No phone in test");
            check("manual exception retains other decisions","SUPPORTED".equals(l.get(A,ID,"me").get("decision"))&&
                    "0".equals(l.get(E,ID,"me").get("at")));
            l.post(A,ID,"appeal",Map.of());
            expect("appeal prevents final",409,()->l.finish(ID));
            l.decide(ID,A,"DIRECT","Rechecked in class");
            l.finish(ID);
            l.login(D,key(),true);
            check("final immutable on device change","SUPPORTED".equals(l.get(D,ID,"me").get("decision")));
            check("audit includes new decisions",l.get(GV,ID,"audit").get("audit").contains("CONFIRM")&&
                    l.get(GV,ID,"audit").get("audit").contains("APPEAL"));
            expect("no post-final edit",409,()->l.decide(ID,A,"ABSENT","Attempt"));
        }
    }
    static void races()throws Exception{
        try(var l=new ClassFixture(2);var ex=Executors.newVirtualThreadPerTaskExecutor()){
            String qr=l.open(ID,List.of(A,B));
            l.record(A,ID,qr);l.record(B,ID,qr);
            String other="LTM05";String qr2=l.open(other,List.of(A));
            l.record(A,other,qr2);
            l.associate(A,AREA,l.t.now);
            var ch=l.probe(A,ID);
            var p=l.signUse(A,ch);
            var wrong=new HashMap<>(ch);wrong.put("sid",other);
            expect("class substitution rejected",403,()->l.confirm(A,ID,l.signUse(A,wrong)));
            l.probe(A,other);
            expect("replay between sessions",403,()->l.confirm(A,other,p));
            var start=new CountDownLatch(1);
            var res=new ArrayList<Future<Boolean>>();
            for(int i=0;i<12;i++)res.add(ex.submit(()->{
                start.await();try{return "SUPPORTED".equals(l.confirm(A,ID,p));}
                catch(Reject e){if(e.code!=403&&e.code!=409)throw e;return false;}
            }));
            start.countDown();int hits=0;
            for(var f:res)if(f.get(5,TimeUnit.SECONDS))hits++;
            check("12 parallel submissions consume one nonce once",hits==1);
            var b=l.signUse(B,l.probe(B,ID));
            l.associate(B,AREA,l.t.now);
            var entered=new CountDownLatch(1);var resume=new CountDownLatch(1);
            var original=l.source;
            l.source=(c,n)->{
                entered.countDown();
                try{if(!resume.await(5,TimeUnit.SECONDS))throw new AssertionError("network under book lock");}
                catch(InterruptedException e){throw new AssertionError(e);}
                return original.read(c,n);
            };
            var inflight=ex.submit(()->{
                try{l.confirm(B,ID,b);return 0;}catch(Reject e){return e.code;}
            });
            check("reached external observation",entered.await(5,TimeUnit.SECONDS));
            l.teach(ID,"close",Map.of());resume.countDown();
            check("close wins against late proof",inflight.get(5,TimeUnit.SECONDS)==409);
            check("receipt preserved",l.get(B,ID,"me").get("decision").equals("UNCHECKED"));
            expect("cannot close unresolved",409,()->l.finish(ID));
            l.teach(ID,"retry",Map.of("version",l.version(ID)));
            l.t.now+=60_000;
            expect("no grace beyond the new window",409,()->l.probe(B,ID));
        }
    }
    public static void main(String[] a)throws Exception{
        access();races();System.out.println("PASS proof "+count);
    }
}
