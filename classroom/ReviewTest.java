package ltm;

import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import static ltm.ClassFixture.*;
import static ltm.Check.*;
import static ltm.Federation.*;

/** Regression tests for the questions raised during the presentation rehearsal. */
public final class ReviewTest {
    static final String S="ASK04",A="SV1",B="SV2",C="SV3",P="/sessions/"+S;
    static int passed;
    static void ok(String name,boolean b){if(!b)throw new AssertionError(name);System.out.println("PASS "+(++passed)+" "+name);}
    static int code(Runnable r){try{r.run();return 200;}catch(Reject e){return e.code;}}
    static String prove(ClassFixture f,String id){return f.confirm(id,S,f.signUse(id,f.probe(id,S)));}
    static void later()throws Exception{
        try(var f=new ClassFixture(3)){
            var qr=f.open(S,List.of(A,B,C));long at=f.t.now;
            for(String who:List.of(A,B,C))f.record(who,S,qr);
            f.associate(A,"B204",at);
            ok("signed mismatch holds the receipt",prove(f,A).equals("WAIT_NETWORK"));
            ok("missing source is inconclusive",prove(f,B).equals("WAIT_NETWORK"));
            f.t.now+=1000;
            for(String who:List.of(A,B))f.associate(who,AREA,f.t.now);
            ok("actual conflict persists on a new correct reading",prove(f,A).equals("PENDING"));
            ok("simple missing data can recover",prove(f,B).equals("SUPPORTED"));
            f.t.now=at+300000;
            f.associate(C,AREA,f.t.now);
            ok("five minute delay stays pending",prove(f,C).equals("PENDING"));
            var row=f.get(C,S,"detail");
            ok("receipt and evidence have different times",row.get("at").equals(""+at)&&
                (""+f.t.now).equals(row.get("evidenceAt"))&&row.get("lastConfirmedAt").equals("0"));
            ok("conflict retained",f.get(A,S,"me").get("reason").equals("ZONE_CONFLICT"));
            ok("delay retained",f.get(C,S,"me").get("reason").equals("LATE_PROOF"));
            f.teach(S,"close",Map.of());
            ok("only individual rows",f.get(GV,S,"exceptions").get("ids").equals("SV1,SV3"));
            ok("premature finalize denied",code(()->f.finish(S))==409);
            f.decide(S,A,"ABSENT","Checked directly");f.decide(S,C,"DIRECT","Confirmed in person");f.finish(S);
            ok("teacher decides",f.get(C,S,"me").get("state").equals("FINAL")&&f.get(A,S,"me").get("decision").equals("ABSENT"));
        }
    }
    static void boundary()throws Exception{
        try(var f=new ClassFixture(2)){
            var qr=f.open(S,List.of(A,B));long at=f.t.now;
            f.record(A,S,qr);f.record(B,S,qr);
            f.t.now=at+90000;f.associate(A,AREA,f.t.now);
            ok("90 s inclusive",prove(f,A).equals("SUPPORTED"));
            f.t.now++;f.associate(B,AREA,f.t.now);
            ok("90 s plus one ms requires the teacher",prove(f,B).equals("PENDING"));
        }
    }
    static Client phone(ClassFixture f,Host h,DatagramSocket blackhole,String id)throws Exception{
        var c=new Client("127.0.0.1",h.http(),blackhole.getLocalPort(),h.certificate());
        var n=c.post("/challenge","user",id).get("nonce");
        c.federate(assertion(id,n,"LOGIN",f.t.now+30000,f.phones.get(id).login(),f.issuer.getPrivate()));
        return c;
    }
    static void fallback()throws Exception{
        try(var f=new ClassFixture(3);var h=new Host(f.book,f.auth,f.dir,f.api,4096,true);
            var sink=new DatagramSocket(new InetSocketAddress("127.0.0.1",0))){
            var a=phone(f,h,sink,A); var b=phone(f,h,sink,B);
            var c=phone(f,h,sink,C);
            String first=f.open(S,List.of(A,B,C));
            var backup=c.send(S,c.post(P+"/admit","qr",first));
            ok("three lost packets: automatic HTTPS recovery",backup.sends==3&&
                backup.status.equals("HTTPS_DELIVERED")&&backup.at==f.t.now);
            ok("receipt is not proof of attendance",c.get(P+"/me").get("decision").equals("UNCHECKED"));
            f.t.now+=598000;
            String qr=f.get(GV,S,"project").get("qr");
            var grant=a.post(P+"/admit","qr",qr);
            long start=System.nanoTime();var r=a.send(S,grant);long spent=(System.nanoTime()-start)/1000000;
            System.out.println("Local elapsed "+spent+" ms");
            ok("two seconds left: bounded retries",r.sends<=1&&spent<2000);
            ok("fallback returns verified receipt",r.status.equals("HTTPS_DELIVERED")&&r.at==f.t.now);
            ok("exactly one HTTPS entry",a.get(P+"/detail").get("via").equals("HTTPS"));
            var other=b.post(P+"/admit","qr",qr);f.teach(S,"close",Map.of());
            var closed=b.send(S,other);
            ok("no write to closed session",closed.at==0&&b.get(P+"/me").get("at").equals("0"));
        }
    }
    static void pacing()throws Exception{
        try(var f=new ClassFixture(3)){
            f.api.pace(25);
            var qr=f.open(S,List.of(A,B,C));
            for(String id:List.of(A,B,C)){
                var g=f.post(id,S,"admit",Map.of("qr",qr));
                ok(id+" server delay",(""+(id.equals(A)?0:id.equals(B)?25:50)).equals(g.get("probeAfterMs")));
                ok(id+" first receipt",recv(f.book,g,packet(g)).status==Wire.RECORDED);
            }
            ok("early challenge deferred",code(()->f.probe(C,S))==429);
            f.t.now+=50;
            var probe=f.probe(C,S);
            ok("nonce life starts after the wait",Long.parseLong(probe.get("until"))==f.t.now+15_000);
            f.associate(C,AREA,f.t.now);
            ok("no need to retake the receipt",f.confirm(C,S,f.signUse(C,probe)).equals("SUPPORTED"));
        }
    }
    static void fence()throws Exception{
        try(var f=new ClassFixture(1);var h=new Host(f.book,f.auth,f.dir,f.api,4096,true);
            var s=new DatagramSocket(new InetSocketAddress("127.0.0.1",0));
            var exec=Executors.newVirtualThreadPerTaskExecutor()){
            var qr=f.open(S,List.of(A));
            var gv=phone(f,h,s,GV);
            var grant=f.post(A,S,"admit",Map.of("qr",qr));
            byte[] dat=packet(grant);
            synchronized(f.book){
                s.send(new DatagramPacket(dat,dat.length,InetAddress.getByName("127.0.0.1"),h.port()));
                for(int n=0;n<150&&h.stats().rx()==0;n++)Thread.sleep(10);
                ok("frame accepted into the queue",h.stats().rx()==1);
                var future=exec.submit(()->code(()->gv.post(P+"/close")));
                int status;
                try{status=future.get(4,TimeUnit.SECONDS);}catch(TimeoutException e){status=0;}
                ok("busy writer: return 503 and leave open",status==503);
            }
            s.setSoTimeout(3000);var reply=new DatagramPacket(new byte[Wire.REPLY+1],Wire.REPLY+1);s.receive(reply);
            ok("ACK after the barrier timeout",reply.getLength()==Wire.REPLY&&
                Wire.open(bytes(grant,"down"),Arrays.copyOf(reply.getData(),Wire.REPLY),2).at==f.t.now);
            gv.post(P+"/close");
            ok("receipt kept when close is retried",f.get(A,S,"me").get("state").equals("REVIEW")
                &&f.get(A,S,"me").get("at").equals(""+f.t.now));
        }
    }
    static void reasons(boolean checkBatch)throws Exception{
        try(var f=new ClassFixture(3)){
            String qr=f.open(S,List.of(A,B,C));
            for(String id:List.of(A,B,C))f.record(id,S,qr);
            // Two signed contradictions, one of them followed by a match.
            for(String id:List.of(A,B)){
                f.associate(id,"B204",f.t.now);prove(f,id);
            }
            f.t.now++;
            f.associate(A,AREA,f.t.now);prove(f,A);
            f.teach(S,"close",Map.of());
            if(checkBatch){
                var batch=Map.of("version",f.version(S),"confirm",S,"direct",C+","+B,"manual","",
                    "absent","","reason","Direct checks");
                ok("signed conflict requires an individual decision",code(()->f.teach(S,"batch",batch))==409);
                ok("the rejected batch leaves the other receipt untouched",
                    f.get(C,S,"me").get("decision").equals("UNCHECKED"));
            }else{
                var first=f.get(GV,S,"summary");
                ok("a risk is not a student appeal",first.get("appeals").equals("0")&&first.get("pending").equals("3"));
                f.post(C,S,"appeal",Map.of());
                ok("one genuine open appeal",f.get(GV,S,"summary").get("appeals").equals("1"));
                f.decide(S,C,"DIRECT","Confirmed in person");
                var last=f.get(GV,S,"summary");
                ok("appeal resolved, two other exceptions remain",last.get("appeals").equals("0")&&last.get("pending").equals("2"));
            }
        }
    }
    public static void main(String[] args)throws Exception{
        if(args.length==0||args[0].equals("later"))later();
        if(args.length==0||args[0].equals("boundary"))boundary();
        if(args.length==0||args[0].equals("fallback"))fallback();
        if(args.length==0||args[0].equals("pacing"))pacing();
        if(args.length==0||args[0].equals("fence"))fence();
        if(args.length==0||args[0].equals("appeals"))reasons(false);
        if(args.length==0||args[0].equals("batch"))reasons(true);
        System.out.println("PASS review "+passed);
    }
}
