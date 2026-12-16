package ltm;

import java.util.*;
import java.util.concurrent.*;
import static ltm.ClassFixture.*;
import static ltm.Check.*;

/** No campus observation, no room sensor. Every assertion is about server-visible evidence. */
public final class OnlineTest {
    static Map<String,String> enter(ClassFixture f,String id,Map<String,String> input){
        return f.api.call(f.tokens.get(id),"POST","/admit",input);
    }
    static void singleEntry()throws Exception{
        try(var f=new ClassFixture(2,true)){
            String qr=f.open("DAY",List.of("SV1"));
            var grant=enter(f,"SV1",Map.of("qr",qr));
            check("one QR resolves the open lesson with no client-provided session ID",
                "DAY".equals(grant.get("sid")) && AREA.equals(grant.get("room")));
        }
    }
    static String sign(ClassFixture f,String id,String sid){
        return f.confirm(id,sid,f.signUse(id,f.probe(id,sid)));
    }
    static String state(ClassFixture f,String id,String sid){
        return f.get(id,sid,"detail").get("decision");
    }
    static void close(ClassFixture f,String sid){f.teach(sid,"close",Map.of());}
    static void finalizeWith(ClassFixture f,String sid,int n){
        f.teach(sid,"finalize",Map.of("version",f.version(sid),"confirm",sid,"acceptSigned",""+n));
    }
    static void open(ClassFixture f,String sid){
        f.api.call(f.tokens.get(GV),"POST","/campus/"+sid+"/open",Map.of());
    }
    static void directory()throws Exception{
        var sequence=List.of(7,7,528,528,7,6).iterator();
        JoinCodes registry=new JoinCodes(limit->sequence.next());
        var one=registry.project("DAY",0,90000,1);
        var two=registry.project("DAYB",0,90000,1);
        var next=registry.project("DAY",0,90000,30000);
        check("collision, leading zeros and quarantine",one.get("code").equals("000007")
            &&two.get("code").equals("000528")&&next.get("code").equals("000006"));
        expect("QR expires at exact boundary",403,()->registry.resolve(Map.of("qr",two.get("qr")),30000));
        expect("previous digits do not enter new round",403,()->registry.resolve(Map.of("code","000007"),30000));
        var recycle=List.of(8,8,21).iterator();
        var recycling=new JoinCodes(n->recycle.next());
        recycling.project("DAY",0,400000,1);
        recycling.project("NEXT",0,400000,160000);
        recycling.project("DAY",0,400000,160001);
        check("refreshing an old display cannot erase a different active code",
            recycling.resolve(Map.of("code","000008"),160002).equals("NEXT"));
        try(var f=new ClassFixture(6,true)){
            var s="DAY";
            f.api.schedule("NONE","HK1","S5",GV,f.t.now,180,AREA,List.of());
            expect("no roster, no projection",409,()->open(f,"NONE"));
            f.api.schedule("BAD","HK1","S5",GV,f.t.now,180,AREA,List.of("UNKNOWN"));
            expect("reject unprovisioned names",403,()->open(f,"BAD"));
            f.api.schedule(s,"HK1","S5",GV,f.t.now,600,AREA,List.of("SV1","SV2","SV3","SV4","SV5","SV6"));
            f.calendar.refresh(s,List.of("SV1","SV2","SV3","SV4","SV5"));
            expect("students cannot open",403,()->f.api.call(f.tokens.get("SV1"),"POST","/campus/"+s+"/open",Map.of()));
            open(f,s);
            var display=f.get(GV,s,"project");
            String qr=display.get("qr"),code=display.get("code");
            check("opaque QR uses 128 bits and a six-digit alternative",qr.length()==22&&code.matches("[0-9]{6}"));
            expect("role bound to user",403,()->enter(f,GV,Map.of("code",code)));
            expect("not enrolled or removed before opening",403,()->enter(f,"SV6",Map.of("code",code)));
            expect("cannot specify session",400,()->enter(f,"SV1",Map.of("sid",s,"qr",qr)));
            expect("only one form of input",400,()->enter(f,"SV1",Map.of("code",code,"qr",qr)));
            expect("no client IP or room assertions",400,()->enter(f,"SV1",Map.of("qr",qr,"room",AREA)));
            expect("no legacy selection endpoint",404,()->f.post("SV1",s,"admit",Map.of("qr",qr)));
            expect("no access to other records",403,()->f.get("SV1",s,"exceptions"));
            expect("no identity provider needed or accepted",404,()->f.api.call("","POST","/campus/identity",Map.of()));
            for(int i=0;i<3;i++)expect("invalid digits "+i,403,()->enter(f,"SV1",Map.of("code","12345")));
            expect("per-account limit applies to QR too",429,()->enter(f,"SV1",Map.of("qr",qr)));
            var g=enter(f,"SV2",Map.of("code",code));
            check("another account still works, no check-in on preview",
                g.get("course").equals("S5")&&g.get("term").equals("HK1")&&state(f,"SV2",s).equals("NO_RECORD"));
            var byQr=Map.of("qr",qr);
            try(var pool=Executors.newVirtualThreadPerTaskExecutor()){
                var tasks=new ArrayList<Future<Integer>>();
                for(int i=0;i<12;i++)tasks.add(pool.submit(()->{
                    try{enter(f,"SV3",byQr);return 201;}catch(Reject e){return e.code;}
                }));
                int ok=0,conflict=0;
                for(var task:tasks){int result=task.get();if(result==201)ok++;if(result==409)conflict++;}
                check("one live ticket per student and lesson under contention",ok==1&&conflict==11);
            }
            f.t.now+=30_000;
            expect("old QR at rollover",403,()->enter(f,"SV4",byQr));
            expect("old digits at rollover",403,()->enter(f,"SV4",Map.of("code",code)));
            f.t.now+=30_000;
            var fresh=f.get(GV,s,"project");
            check("limit clears and display rotates",enter(f,"SV1",Map.of("qr",fresh.get("qr"))).get("sid").equals(s));
            close(f,s);
            expect("closed even if code timer has time left",403,()->enter(f,"SV5",Map.of("code",fresh.get("code"))));
        }
    }
    static void conflict()throws Exception{
        try(var f=new ClassFixture(2,true)){
            var a="DAY";var b="OTHER";
            String x=f.open(a,List.of("SV1","SV2"));
            f.auth.assign(GV,"ALT");f.auth.assign("SV1","ALT");
            f.api.schedule(b,"HK1","ALT",GV,f.t.now,600,"B204",List.of("SV1"));
            open(f,b);
            String y=f.get(GV,b,"project").get("qr");
            check("two open courses still lead to SCAN",f.api.call(f.tokens.get("SV1"),"GET","/campus/home",Map.of())
                    .equals(Map.of("action","SCAN")));
            expect("other course",403,()->enter(f,"SV2",Map.of("qr",y)));
            f.record("SV1",a,x);f.record("SV1",b,y);f.record("SV2",a,x);
            var v=sign(f,"SV2",a);
            check("no service for Wi-Fi",v.equals("SIGNED"));
            try(var pool=Executors.newVirtualThreadPerTaskExecutor()){
                var left=pool.submit(()->sign(f,"SV1",a));
                var right=pool.submit(()->sign(f,"SV1",b));
                check("simultaneous signatures in different rooms",Set.of(left.get(),right.get()).equals(Set.of("SIGNED","PENDING")));
            }
            check("isolate this person in both rosters, keep the other signature",
                    state(f,"SV1",a).equals("PENDING")&&state(f,"SV1",b).equals("PENDING")&&
                    f.get(GV,a,"exceptions").get("reviewIds").equals("SV1")&&state(f,"SV2",a).equals("SIGNED"));
            close(f,a);close(f,b);
            expect("no implicit acceptance",400,()->f.finish(a));
            expect("a conflict blocks acceptance",409,()->finalizeWith(f,a,1));
            f.decide(a,"SV1","DIRECT","Confirmed in this room");
            f.decide(b,"SV1","ABSENT","Instructor checked the other room");
            expect("inaccurate count",409,()->finalizeWith(f,a,2));
            finalizeWith(f,a,1);finalizeWith(f,b,0);
            check("direct, accepted and absent remain separate",state(f,"SV1",a).equals("DIRECT")
              &&state(f,"SV2",a).equals("ACCEPTED")&&state(f,"SV1",b).equals("ABSENT"));
            expect("final cannot be rewritten",409,()->f.decide(a,"SV2","ABSENT","Changed decision"));
        }
    }
    static void distinctions()throws Exception{
        try(var f=new ClassFixture(10,true)){
            String s="DAY";
            String qr=f.open(s,List.of("SV1","SV2","SV3","SV4","SV5","SV6","SV7","SV8","SV9","SV10"));
            for(int i:List.of(1,2,3,4,6,8,10))f.record("SV"+i,s,qr);
            for(int i:List.of(1,2,4,8,10))check("valid signature "+i,sign(f,"SV"+i,s).equals("SIGNED"));
            check("in-room owner and remote owner given a live code are indistinguishable",
                f.get("SV1",s,"detail").equals(f.get("SV2",s,"detail")));
            var p=f.probe("SV3",s);
            expect("a different key cannot confirm a loaned phone",403,
                ()->f.confirm("SV3",s,signUse("SV3",p,f.phones.get("SV2").use().getPrivate())));
            expect("role cannot issue a proof for an absent record",409,()->f.probe("SV9",s));
            f.t.now+=15_000;
            expect("stale request",403,()->f.confirm("SV3",s,f.signUse("SV3",p)));
            close(f,s);
            var x=f.get(GV,s,"exceptions");
            check("technical, no record and conflict buckets are distinct",x.get("waitingCount").equals("2")&&
                x.get("missingCount").equals("3")&&x.get("reviewIds").isEmpty()&&x.get("signedCount").equals("5"));
            expect("students never finalize",403,()->f.post("SV1",s,"finalize",Map.of()));
            expect("no bulk default absence",404,()->f.teach(s,"batch",Map.of("direct","","manual","","absent","SV5,SV7,SV9",
                "version",f.version(s),"confirm",s,"reason","Not logged")));
            expect("no silent absence",409,()->finalizeWith(f,s,5));
            var revised=f.teach(s,"retry",Map.of("version",f.version(s)));
            check("retry proves existing receipt only",sign(f,"SV6",s).equals("SIGNED"));
            expect("network outage creates no backdated check-in",403,()->enter(f,"SV7",Map.of("qr",qr)));
            expect("only one retry window",409,()->f.teach(s,"retry",Map.of("version",f.version(s))));
            expect("old screen cannot alter the roster",409,()->f.teach(s,"finalize",
                Map.of("confirm",s,"version",revised.get("version"),"acceptSigned","6")));
            f.post("SV4",s,"appeal",Map.of());
            check("appeal changes only its row",state(f,"SV4",s).equals("PENDING")&&state(f,"SV1",s).equals("SIGNED"));
            expect("repeated appeal rejected",409,()->f.post("SV4",s,"appeal",Map.of()));
            expect("empty reason refused",400,()->f.decide(s,"SV4","DIRECT",""));
            f.decide(s,"SV2","ABSENT","Independent check contradicted the signature");
            f.decide(s,"SV3","DIRECT","Key unavailable but seen");
            f.decide(s,"SV4","DIRECT","Instructor resolved the appeal");
            f.decide(s,"SV5","MANUAL","Phone unavailable and seen");
            f.decide(s,"SV7","EXCUSED","Leave approved by instructor");
            f.decide(s,"SV8","PARTIAL","Arrived late or left early");
            f.decide(s,"SV9","ABSENT","Independently checked by the instructor");
            var summary=f.get(GV,s,"summary");
            check("tally before approval does not count digital rows as observed",
              summary.get("present").equals("3")&&summary.get("signed").equals("3")&&summary.get("excused").equals("1")
               &&summary.get("partial").equals("1")&&summary.get("absent").equals("2")&&summary.get("pending").equals("0"));
            finalizeWith(f,s,3);
            var fin=f.get(GV,s,"summary");
            check("teacher accepts three submissions explicitly, without claiming observation",
                fin.get("accepted").equals("3")&&fin.get("signed").equals("0")&&fin.get("present").equals("3"));
            check("manual decision has no fabricated time",f.get("SV5",s,"detail").get("at").equals("0")
               &&!f.get("SV2",s,"detail").get("at").equals("0"));
        }
    }
    static void lateAndMoved()throws Exception{
        try(var f=new ClassFixture(3,true)){
            String qr=f.open("DAY",List.of("SV1","SV2","SV3"));
            for(int i=1;i<=3;i++)f.record("SV"+i,"DAY",qr);
            var nonce=f.probe("SV1","DAY");var proof=f.signUse("SV1",nonce);
            f.confirm("SV1","DAY",proof);
            expect("cannot replay proof after successful confirm",403,()->f.confirm("SV1","DAY",proof));
            f.login("SV1",key(),true);
            check("trusted device retirement marks an unfinalized signature for review",state(f,"SV1","DAY").equals("PENDING"));
            f.t.now+=90_000;
            check("exact 90 s limit",sign(f,"SV2","DAY").equals("SIGNED"));
            f.t.now++;
            check("late signature requires individual review",sign(f,"SV3","DAY").equals("PENDING"));
            check("only two exceptions",f.get(GV,"DAY","exceptions").get("reviewIds").equals("SV1,SV3"));
        }
    }
    static void importRoster()throws Exception{
        try(var f=new ClassFixture(2,true)){
            var p=f.dir.resolve("ids.csv");
            try{
                for(String body:List.of("student","student\nSV1\nSV1","id,name\nSV1,Test","student\nGV01",
                        "student\nUNKNOWN","student\nSV1\n=0","student\nSV1;SV2","student\nSV2\n\nSV1")){
                    java.nio.file.Files.writeString(p,body);
                    try{LocalRoster.read(p,f.auth,"S5");throw new AssertionError("bad roster accepted");}
                    catch(Reject e){check("invalid roster rejected "+count,e.code==400||e.code==403);}
                }
                java.nio.file.Files.writeString(p,"\ufeffstudent\r\nSV1\r\nSV2\r\n");
                check("trusted exported identifiers only",LocalRoster.read(p,f.auth,"S5").equals(List.of("SV1","SV2")));
            }finally{java.nio.file.Files.deleteIfExists(p);}
        }
    }
    static void rosterUpdate()throws Exception{
        try(var f=new ClassFixture(4,true)){
            String s="DAY";
            String qr=f.open(s,List.of("SV1","SV2","SV3"));
            f.record("SV1",s,qr);sign(f,"SV1",s);
            f.record("SV2",s,qr);
            var probe=f.probe("SV2",s);
            var issued=enter(f,"SV3",Map.of("qr",qr));
            var before=f.version(s);
            f.calendar.refresh(s,List.of("SV4"));
            expect("cannot re-enter after a trusted withdrawal",403,()->enter(f,"SV1",Map.of("qr",qr)));
            expect("a retired pending nonce cannot confirm",409,()->f.confirm("SV2",s,f.signUse("SV2",probe)));
            check("retired grant cannot create a new receipt",f.book.udp(packet(issued))==null);
            check("receipt retained but excluded from approval",!f.version(s).equals(before)&&
                state(f,"SV1",s).equals("WITHDRAWN")&&f.get("SV1",s,"detail").get("at").equals(""+f.t.now));
            expect("pending additions not visible before approval",403,()->enter(f,"SV4",Map.of("qr",qr)));
            var delta=f.api.call(f.tokens.get(GV),"GET","/campus/"+s+"/diff",Map.of());
            check("only genuine addition is pending",delta.get("add").equals("SV4")&&delta.get("remove").isEmpty());
            f.api.call(f.tokens.get(GV),"POST","/campus/"+s+"/apply",Map.of("digest",delta.get("digest")));
            f.record("SV4",s,qr);sign(f,"SV4",s);
            close(f,s);
            expect("teacher cannot overwrite withdrawn row",409,()->f.decide(s,"SV1","DIRECT","Seen"));
            expect("no unauthorized reopening",409,()->f.post("SV1",s,"appeal",Map.of()));
            finalizeWith(f,s,1);
            var tally=f.get(GV,s,"summary");
            check("separate withdrawn students from attendance",tally.get("withdrawn").equals("3")&&
                  tally.get("accepted").equals("1")&&tally.get("absent").equals("0"));
            expect("source change cannot edit a final lesson",409,()->f.calendar.refresh(s,List.of("SV1")));
        }
    }
    public static void main(String[] args)throws Exception{
        singleEntry();directory();importRoster();conflict();distinctions();lateAndMoved();rosterUpdate();
        System.out.println("PASS online "+count);
    }
}
