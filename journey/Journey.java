package ltm;

import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.IntStream;
import static ltm.JourneyTest.*;
import static ltm.Check.*;
import static ltm.Federation.*;

/** Lab process only. Supply the directory once. All actions of students and teachers use sockets. */
final class Journey {
    static final String TEACHER="gv5";
    static final List<String> ROSTER=IntStream.rangeClosed(1,107).mapToObj(n->"SV"+n).toList();
    static List<String> ids(){return ROSTER;}
    final Lab lab;
    final Room room;
    final KeyPair issuer=key(),reader=key();
    final CardDesk desk=new CardDesk(reader.getPrivate());
    final Map<String,KeyPair> keys=new HashMap<>(),cards=new HashMap<>();
    final Map<Case,String> exports=new EnumMap<>(Case.class);
    final Map<String,Client> users=new HashMap<>();
    final long start;
    Auth auth;
    Campus api;
    Journey(Lab lab,Room room)throws Exception{
        this.lab=lab;this.room=room;this.start=lab.t.now;
        for(String id:ROSTER){
            keys.put(id,key());var card=key();cards.put(id,card);desk.register(id,card.getPublic());
        }
        for(String id:List.of(TEACHER,"gv6","SV108"))keys.put(id,key());
    }
    void startServices()throws Exception{
        lab.book.close();auth=new Auth(lab.t);
        lab.book=new Book(lab.folder.resolve("journal"),lab.secret,auth,lab.t,150,true);
        api=new Campus(auth,lab.book,issuer.getPublic(),lab.t);
        for(var entry:keys.entrySet()){
            var id=entry.getKey();
            auth.provision(id,id.startsWith("gv"),"S5",entry.getValue().getPublic());
            if(id.startsWith("SV"))api.person(id,"Sinh viên "+id,"22A");
        }
        // A restarted directory has only the original list, even for previously approved additions.
        for(Case c:Case.values()){
            api.slot(c.sid(),"HK1","S5",TEACHER,start,600,room.name,room.publicKey(),ROSTER.subList(0,106));
            if(c==Case.CARD_REQUIRED)api.requireCard(c.sid(),reader.getPublic());
        }
        users.clear();
    }
    Client signIn(Host host,int port,String id,String action)throws Exception{
        var cl=new Client("127.0.0.1",host.http(),port,host.certificate());
        var nonce=cl.post("/challenge","user",id).get("nonce");
        cl.federate(Federation.assertion(id,nonce,action,lab.t.now+30000,keys.get(id),issuer.getPrivate()));
        users.put(id,cl);return cl;
    }
    void run()throws Exception{
        startServices();
        try(var host=new Host(lab.book,auth,lab.folder,api,4096,true)){
            for(String id:keys.keySet())signIn(host,host.port(),id,"LOGIN");
            var original=users.get("SV3");keys.put("SV3",key());
            signIn(host,host.port(),"SV3","MOVE");
            expect("old account token after key change",401,()->original.get("/campus/home"));
            var gv=users.get(TEACHER);
            check("only the teacher's term",gv.get("/campus/terms").get("terms").equals("HK1"));
            check("all four scheduled lessons",gv.post("/campus/schedule","term","HK1").get("slots").lines().count()==4);
            for(Case c:Case.values()){
                try(var lost=new Relay(host,Relay.Case.DROP_ACK);var none=new Relay(host,Relay.Case.NO_UDP)){
                    signIn(host,lost.port(),"SV1","LOGIN");signIn(host,none.port(),MISS,"LOGIN");
                    conduct(c);
                    check(c+" fault model",lost.sameBytes&&lost.requests>=2&&none.sameBytes&&none.requests==3&&none.replies==0);
                }
            }
        }
    }
    void conduct(Case c)throws Exception {
        String sid=c.sid(),s="/sessions/"+sid,p="/campus/"+sid;
        var gv=users.get(TEACHER);
        gv.post(p+"/open","mode","ASSISTED");
        check(sid+" starts with 106",gv.get(s+"/summary").get("total").equals("106"));
        api.refresh(sid,ROSTER);
        var plan=gv.get(p+"/diff");
        check(sid+" preview one addition",plan.get("add").equals(AWAY)&&plan.get("remove").isBlank());
        expect(sid+" before approval",403,()->users.get(AWAY).get(s+"/detail"));
        gv.post(p+"/apply","digest",plan.get("digest"));
        api.refresh(sid,ROSTER.subList(0,106));
        check(sid+" approved participant retains access",users.get(AWAY).get("/campus/home").get("slots").equals(sid));
        expect(sid+" another teacher",403,()->users.get("gv6").get(s+"/project"));
        check(sid+" filter by ID",gv.post(p+"/search","q","sv107").get("ids").equals(AWAY));
        var display=gv.get(s+"/project");
        String qr=Projection.roundtrip(display);
        check(sid+" QR decoded",qr.equals(display.get("qr"))&&display.get("code").length()==4);
        submitAll(c,s,p,qr,display.get("code"));
        lab.t.now+=9000;
        gv.post(s+"/close");
        var summary=gv.get(s+"/summary");
        check(sid+" 106 receipts and 106 room observations",summary.get("received").equals("106")&&summary.get("room").equals("106"));
        review(c,s,summary);
        lab.t.now+=1000;
        var csv=gv.get(s+"/export").get("csv");
        JourneyTest.audit(c,csv,gv.get(s+"/summary"));
        exports.put(c,csv);
        expect(sid+" no roster to student",403,()->users.get("SV1").get(s+"/export"));
        check(sid+" lost ACK still has a time",users.get("SV1").get(s+"/detail").get("at").equals(""+(lab.t.now-10_000)));
        check(sid+" clock of the decision differs",users.get(MISS).get(s+"/detail").get("judged").equals(""+(lab.t.now-1000)));
        check(sid+" other transport",users.get("SV2").get(s+"/detail").get("via").equals("HTTPS")
              &&users.get("SV2").get(s+"/detail").get("entry").equals("CODE4"));
    }
    void submitAll(Case c,String s,String p,String qr,String code)throws Exception{
        var begin=new CountDownLatch(1);
        var jobs=new ArrayList<Future<Boolean>>();
        try(var pool=Executors.newFixedThreadPool(12)){
            // Interleave distinct accounts through a bounded pool. This is a functional test, not a load measurement.
            var order=new ArrayList<>(ROSTER);
            Collections.swap(order,0,105);
            for(String id:order)jobs.add(pool.submit(()->{
                begin.await(10,TimeUnit.SECONDS);
                var cl=users.get(id);boolean web=id.equals("SV2");
                var grant=cl.post(s+"/admit",web?"code":"qr",web?code:qr);
                boolean ok;
                if(web){
                    byte[] frame=packet(grant);
                    byte[] response=dec(cl.post(s+"/deliver","frame",enc(frame)).get("ack"));
                    var ack=Wire.open(bytes(grant,"down"),response,2);
                    var request=Wire.open(bytes(grant,"up"),frame,1);
                    ok=ack!=null&&ack.status==1&&ack.at==lab.t.now&&Arrays.equals(ack.rid,request.rid)
                            &&Arrays.equals(ack.tid,request.tid);
                }else{
                    var response=cl.send(c.sid(),grant);
                    if(id.equals(MISS))ok=response.status.equals("NEEDS_REVIEW")&&response.at==0&&response.sends==3;
                    else if(id.equals("SV1"))ok=response.status.equals("ALREADY_RECORDED")&&response.at==lab.t.now;
                    else ok=response.at==lab.t.now&&Set.of("RECORDED","ALREADY_RECORDED").contains(response.status);
                }
                if(!ok)throw new AssertionError("bad receipt for "+id);
                return submitRoom(c,p,id,cl);
            }));
            begin.countDown();
            int correct=0;
            for(var job:jobs)if(job.get(50,TimeUnit.SECONDS))correct++;
            check(c+" responses and room decisions for every participant",correct==107);
        }
    }
    boolean submitRoom(Case c,String p,String id,Client cl)throws Exception{
        if(id.equals(AWAY)&&c!=Case.CARD_REQUIRED)return true;
        var form=new HashMap<>(room.respond(cl.post(p+"/nonce"),keys.get(id).getPrivate()));
        if(c==Case.CARD_REQUIRED){
            byte[] ctx=CardDesk.context(c.sid(),room.name,form.get("nonce"),form.get("roomSig"));
            var card=cards.get(id.equals(AWAY)?"SV1":id);
            form.put("cardSig",desk.tap(card.getPublic(),ctx,sign(card.getPrivate(),ctx)));
        }
        try{
            String result=cl.raw("POST",p+"/presence",Form.encode(form)).get("state");
            return !id.equals(AWAY)&&result.equals("ROOM");
        }catch(Reject e){
            if(id.equals(AWAY)&&c==Case.CARD_REQUIRED&&e.code==403)return true;
            throw e;
        }
    }

    private Map<String,String> batch(String s,String sid,String version,String direct){
        return users.get(TEACHER).post(s+"/batch","confirm",sid,"version",version,"direct",direct,
                "manual",MISS,"absent",AWAY,"reason","Đã đối chiếu từng người tại phòng");
    }
    private void review(Case c,String s,Map<String,String> summary){
        var gv=users.get(TEACHER);String sid=c.sid();
        String trust=c==Case.UNTRUSTED?"no":"yes";
        var plan=gv.post(s+"/triage","headcount","106","trusted",trust,"version",summary.get("version"));
        var ids=new TreeSet<>(List.of(plan.get("sample").split(",")));
        check(sid+" matched identities",plan.get("matched").equals("105")&&ids.contains(MISS)&&ids.contains(AWAY)
                &&ids.size()==(c==Case.UNTRUSTED?107:5));
        ids.remove(MISS);ids.remove(AWAY);
        var old=plan.get("version");
        expect(sid+" premature final",409,()->gv.post(s+"/finalize","version",old,"confirm",sid));
        // The first row is eligible for DIRECT but the second has no timestamp.
        expect(sid+" reject invalid mixed request",409,()->gv.post(s+"/batch","version",old,"confirm",sid,
            "direct",ids.first()+","+MISS,"manual","","absent",AWAY,"reason","Kiểm điều kiện"));
        var before=gv.get(s+"/summary");
        check(sid+" failed batch kept the exact state",old.equals(before.get("version"))&&before.get("present").equals("0")
                &&before.get("absent").equals("0")&&users.get(ids.first()).get(s+"/me").get("decision").equals("UNCHECKED"));
        String direct=String.join(",",ids);
        if(c==Case.LATE_APPEAL){
            String extra=ROSTER.stream().filter(id->!ids.contains(id)&&!id.equals(MISS)&&!id.equals(AWAY)).findFirst().orElseThrow();
            var student=users.get(extra);
            check("prior state explicitly supported",student.get(s+"/me").get("decision").equals("SUPPORTED"));
            student.post(s+"/appeal");
            expect("stale version after late appeal",409,()->batch(s,sid,old,direct));
            String pending=gv.get(s+"/summary").get("version");
            var result=batch(s,sid,pending,direct);
            expect("pending appeal prevents final",409,()->gv.post(s+"/finalize","version",result.get("version"),"confirm",sid));
            gv.post(s+"/review","version",result.get("version"),"decision","DIRECT","student",extra,
                    "seen","yes","pin","","reason","Đã gặp riêng theo đề nghị");
        }else batch(s,sid,old,direct);
        gv.post(s+"/finalize","version",gv.get(s+"/summary").get("version"),"confirm",sid);
        System.out.println("TRACE "+sid+" mode="+plan.get("mode")+" matches=105 selected="+plan.get("sample")+
                " additional="+(c==Case.LATE_APPEAL?1:0));
    }
    void reopen()throws Exception{
        startServices();
        try(var host=new Host(lab.book,auth,lab.folder,api,4096,true)){
            for(String id:keys.keySet())signIn(host,host.port(),id,"LOGIN");
            var gv=users.get(TEACHER);
            check("all four histories after restart",gv.post("/campus/history","term","HK1").get("total").equals("4"));
            for(Case c:Case.values()){
                var s="/sessions/"+c.sid();
                check(c+" identical original CSV after restart",gv.get(s+"/export").get("csv").equals(exports.get(c)));
            }
            var absent=users.get(AWAY).post("/campus/history","term","HK1");
            check("approved addition retained after directory reload",absent.get("total").equals("4")&&absent.get("absent").equals("4"));
            check("private history remains private",users.get("SV108").post("/campus/history","term","HK1").get("rows").isEmpty());
            expect("no other teacher",403,()->users.get("gv6").get("/sessions/J401/export"));
            int checked=0;
            for(String id:ROSTER){
                var rows=users.get(id).post("/campus/history","term","HK1").get("rows").split("\n");
                if(rows.length!=4)throw new AssertionError("lesson count "+id);
                for(int i=0;i<rows.length;i++){
                    var a=rows[i].split("\\|");
                    if(!a[0].equals(Case.values()[i].sid())||Long.parseLong(a[4])!=(id.equals(MISS)?0:start+i*10000L))
                        throw new AssertionError("time changed "+id);
                    if(id.equals(AWAY)&&!a[5].equals("ABSENT")||id.equals(MISS)&&!a[5].equals("MANUAL"))
                        throw new AssertionError("wrong person "+id);
                    checked++;
                }
            }
            check("all 428 individual history rows and timestamps match after restart",checked==428);
        }
    }
}
