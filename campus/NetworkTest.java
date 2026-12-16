package ltm;
import java.security.*;
import java.util.*;
import static ltm.Check.*;
import static ltm.Federation.*;

/** A real TLS server, UDP for the 62/71 byte pair, and a second loopback UDP socket in the room. */
public final class NetworkTest {
    static final String GV="gv5", FIRST="LTM10", S="/sessions/LTM10", R="/campus/LTM10";
    static final String A="SV01",B="SV02",C="SV03";
    static final class Fixture implements AutoCloseable{
        final Lab lab=new Lab();
        final KeyPair authority=key();
        final Room room=new Room("A301");
        final Campus school;
        final Host host;
        final Map<String,Client> clients=new HashMap<>();
        Fixture()throws Exception{
            lab.book.close();lab.book=new Book(lab.folder.resolve("journal"),lab.secret,lab.auth,lab.t,150,true);
            for(String id:List.of(GV,"gv6",A,B,C,"SV04")){
                lab.add(id,id.startsWith("gv"),"S5");
            }
            school=new Campus(lab.auth,lab.book,authority.getPublic(),lab.t);
            school.person(A,"Đỗ Hồng An","22A");school.person(B,"Lê Duy Anh","22A");
            school.person(C,"Ngô Hùng","22B");school.person("SV04","Võ Linh","22B");
            for(String sid:List.of(FIRST,"LTM11","LTM12","LTM13")){
                school.slot(sid,sid.equals("LTM13")?"HK2":"HK1","S5",sid.equals("LTM12")?"gv6":GV,
                    lab.t.now+(sid.equals("LTM13")?86_400_000:0),600,room.name,room.publicKey(),List.of(A,B));
            }
            host=new Host(lab.book,lab.auth,lab.folder,school);
            for(var id:lab.pairs.keySet())clients.put(id,connect(id,lab.pairs.get(id),"LOGIN"));
        }
        Client connect(String id,KeyPair holder,String op)throws Exception{
            var client=new Client("127.0.0.1",host.http(),host.port(),host.certificate());
            String nonce=client.post("/challenge","user",id).get("nonce");
            client.federate(Federation.assertion(id,nonce,op,lab.t.now+30_000,holder,authority.getPrivate()));
            return client;
        }
        Client who(String id){return clients.get(id);}
        void start(String sid){
            who(GV).post("/campus/"+sid+"/open","mode","ASSISTED");
        }
        void closeRound(){who(GV).post(S+"/close");}
        Map<String,String> proof(String id,String path)throws Exception{
            var challenge=who(id).post(path+"/nonce");
            return room.respond(challenge,lab.pairs.get(id).getPrivate());
        }
        Map<String,String> submit(String id,String path,Map<String,String> proof){
            return who(id).raw("POST",path+"/presence",Form.encode(proof));
        }
        public void close()throws Exception{
            host.close();room.close();lab.close();
        }
    }
    static void directory(Fixture y)throws Exception{
        Client gv=y.who(GV),a=y.who(A),b=y.who(B),outside=y.who(C);
        check("A05 no open class before teacher starts",a.get("/campus/home").get("action").equals("EMPTY"));
        check("A07 terms scoped to teacher",gv.get("/campus/terms").get("terms").equals("HK1,HK2"));
        var list=gv.post("/campus/schedule","term","HK1").get("slots");
        check("A06 teacher's own calendar only",list.contains(FIRST)&&list.contains("LTM11")&&!list.contains("LTM12")&&!list.contains("LTM13"));
        expect("A06 cannot begin another teacher's class",403,()->y.start("LTM12"));
        expect("A06 cannot start next semester",409,()->y.start("LTM13"));
        expect("B01 cannot submit arbitrary names through legacy path",403,()->gv.post("/sessions","sid","BYPASS"));
        y.start(FIRST);
        check("B01 roster comes from server snapshot",gv.get(S).get("total").equals("2"));
        check("A05 deep link to single class",a.get("/campus/home").get("action").equals("OPEN"));
        check("A05 no roster leakage",outside.get("/campus/home").get("action").equals("EMPTY"));
        y.start("LTM11");
        check("A05 selection required if more than one",a.get("/campus/home").get("action").equals("CHOOSE"));
        y.school.refresh(FIRST,List.of(A,B,C));
        var plan=gv.get(R+"/diff");
        check("B03 preview before add",plan.get("add").equals(C)&&plan.get("remove").isEmpty());
        y.school.refresh(FIRST,List.of(A,C));
        expect("B03 stale preview",409,()->gv.post(R+"/apply","digest",plan.get("digest")));
        var deletion=gv.get(R+"/diff");
        expect("B03 no silent deletion",409,()->gv.post(R+"/apply","digest",deletion.get("digest")));
        y.school.refresh(FIRST,List.of(A,B,C));
        gv.post(R+"/apply","digest",gv.get(R+"/diff").get("digest"));
        check("B03 visible only after approval",outside.get("/campus/home").get("action").equals("OPEN")&&gv.get(S).get("total").equals("3"));
        expect("B03 no unapproved raw extension",403,()->gv.post(S+"/extend","add","SV04"));
        check("B04 name without diacritics",gv.post(R+"/search","q","do hong").get("ids").equals(A));
        check("B04 student ID",gv.post(R+"/search","q",B).get("ids").equals(B));
        check("B04 class group",gv.post(R+"/search","q","22B").get("ids").equals(C));
        expect("B04 student cannot search classmates",403,()->b.post(R+"/search","q","22A"));
        var project=gv.get(S+"/project");
        var t=a.post(S+"/admit","qr",Projection.roundtrip(project));
        check("C01 QR through TLS to real UDP",a.send(FIRST,t).status.equals("RECORDED"));
        var manual=b.post(S+"/admit","code",project.get("code"));
        byte[] frame=packet(manual);
        var reply=b.post(S+"/deliver","frame",enc(frame));
        check("A01 HTTPS fallback after granting ticket",Wire.open(bytes(manual,"down"),dec(reply.get("ack")),2).status==1);
        y.closeRound();
        gv.post(S+"/triage","headcount","2","trusted","no","version",gv.get(S).get("version"));
        gv.post(S+"/batch","version",gv.get(S).get("version"),"confirm",FIRST,"direct",A+","+B,"absent",C,
            "manual","","reason","Students checked in class");
        gv.post(S+"/finalize","version",gv.get(S).get("version"),"confirm",FIRST);
        var own=outside.post("/campus/history","term","HK1");
        check("C07 absences count only final own records",own.get("absent").equals("1")&&!own.get("rows").contains(A));
        check("C08 history contains method and server time",b.post("/campus/history","term","HK1").get("rows")
                .contains("CODE4|HTTPS|"+y.lab.t.now));
        expect("C07 no other user parameter",400,
            ()->a.post("/campus/history","term","HK1","user",B));
        var past=gv.post("/campus/history","term","HK1").get("rows");
        check("B05 lists own final lessons only",past.contains(FIRST)&&!past.contains("LTM11")&&!past.contains("LTM12"));
    }
    static void presence(Fixture y)throws Exception{
        y.start(FIRST);y.start("LTM11");
        var a=y.proof(A,R);
        expect("wrong session",403,()->y.submit(A,"/campus/LTM11",a));
        expect("wrong account",403,()->y.submit(B,R,a));
        var forged=new HashMap<>(a);forged.put("roomSig",enc(Wire.random(64)));
        expect("wrong room key",403,()->y.submit(A,R,forged));
        var pair=new HashMap<>(a);pair.put("signature",enc(Wire.random(64)));
        expect("wrong device signature",403,()->y.submit(A,R,pair));
        check("two accepted signatures produce only ROOM",y.submit(A,R,a).get("state").equals("ROOM")&&
             y.who(A).get(S+"/detail").get("at").equals("0"));
        expect("room nonce spent",403,()->y.submit(A,R,a));
        var expired=y.proof(B,R);y.lab.t.now+=15_000;
        expect("deadline for proof",403,()->y.submit(B,R,expired));
        var old=y.proof(B,R);
        var next=key();var replacement=y.connect(B,next,"MOVE");
        expect("old session inactive",401,()->y.who(B).get(S+"/me"));
        y.clients.put(B,replacement);
        expect("nonce bound to original token",403,()->y.submit(B,R,old));
        y.lab.pairs.put(B,next);
        var valid=y.proof(B,R);y.closeRound();
        expect("room evidence after close",409,()->y.submit(B,R,valid));
        var a2=y.connect(A,key(),"MOVE");
        check("change invalidates prior room signal before FINAL",a2.get(S+"/detail").get("room").equals("0"));
    }
    static void concurrent(Fixture y)throws Exception{
        y.start(FIRST);
        var stale=y.proof(A,R);var active=y.proof(A,R);
        expect("new nonce supersedes previous request",403,()->y.submit(A,R,stale));
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(6)){
            var gate=new java.util.concurrent.CyclicBarrier(6);
            var waits=new ArrayList<java.util.concurrent.Future<Integer>>();
            for(int i=0;i<6;i++)waits.add(pool.submit(()->{
                gate.await(4,java.util.concurrent.TimeUnit.SECONDS);
                try{return y.submit(A,R,active).get("state").equals("ROOM")?1:-1;}
                catch(Reject e){if(e.code==403)return 0;throw e;}
            }));
            int accepted=0;
            for(var future:waits)accepted+=future.get();
            check("six simultaneous submissions, one accepted",accepted==1);
            check("one room event after race",y.who(GV).get(S+"/summary").get("room").equals("1"));
        }
    }
    public static void main(String[] args)throws Exception{
        try(var y=new Fixture()){directory(y);}
        try(var y=new Fixture()){presence(y);}
        try(var y=new Fixture()){concurrent(y);}
        System.out.println("PASS network "+count);
    }
}
