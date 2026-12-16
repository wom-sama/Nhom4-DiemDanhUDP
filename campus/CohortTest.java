package ltm;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;
import static ltm.Check.*;
import static ltm.Federation.*;

/**
 * Each row of the ground truth is fixed before drawing the audit sample.
 * The teacher simulator reveals identity only on the rows chosen by the policy.
 * Business clock scripted. TLS routing is exercised separately by NetworkTest.
 */
public final class CohortTest implements AutoCloseable {
    enum Case { CLEAN, ACK_LOST, NO_UDP, NO_ROOM, NEITHER, SHARE, SWAP, OUTAGE, UNTRUSTED,
                RELAY, LOAN, RELAY_VISITOR, LOAN_VISITOR, DISPUTED }
    record Fact(String who,boolean present,boolean submit,boolean nearby,boolean relayed){}
    private static List<Fact> truth(Case which,int n){
        var fixed=new ArrayList<Fact>();
        for(int i=1;i<=n;i++){
            boolean last=i==n;
            boolean proxy=last&&EnumSet.of(Case.SHARE,Case.SWAP,Case.RELAY,Case.LOAN,Case.RELAY_VISITOR,Case.LOAN_VISITOR).contains(which);
            boolean missing=(last&&EnumSet.of(Case.NO_UDP,Case.NEITHER,Case.DISPUTED).contains(which))||which==Case.SWAP&&i==n-1;
            boolean excluded=which==Case.OUTAGE||last&&EnumSet.of(Case.NO_ROOM,Case.NEITHER,Case.SHARE,Case.SWAP,Case.DISPUTED).contains(which);
            fixed.add(new Fact("SV"+i,!proxy,!missing,!excluded,last&&(which==Case.RELAY||which==Case.RELAY_VISITOR)));
        }
        return List.copyOf(fixed);
    }
    final Time t=new Time();
    final Path dir=Files.createTempDirectory("case-");
    final String secret=UUID.randomUUID().toString();
    final Auth auth=new Auth(t);
    final Book book=new Book(dir.resolve("book"),secret,auth,t,150,true);
    final KeyPair issuer=key();
    final Campus api=new Campus(auth,book,issuer.getPublic(),t);
    final Federation federation=new Federation(auth,book,issuer.getPublic(),t);
    final Host host=new Host(book,auth,dir,api);
    final Room room=new Room("A301");
    final DatagramSocket socket=new DatagramSocket();
    final Map<String,String> tokens=new HashMap<>();
    final Map<String,PrivateKey> privateKeys=new HashMap<>();
    final String teacher="GV01";
    int round;
    final PrintWriter scores;
    final PrintWriter detail;
    String sid,base,extra;
    CohortTest()throws Exception{this(false);}
    CohortTest(boolean extraRun)throws Exception{
        scores=extraRun?new PrintWriter(OutputStream.nullOutputStream()):new PrintWriter("cohorts.csv","UTF-8");
        detail=extraRun?new PrintWriter(OutputStream.nullOutputStream()):
            new PrintWriter(new GZIPOutputStream(Files.newOutputStream(Path.of("ground-truth.csv.gz"))));
        socket.connect(InetAddress.getByName("127.0.0.1"),host.port());socket.setSoTimeout(2500);
        for(int i=0;i<=150;i++){
            String user=i==0?teacher:"SV"+i;
            var kp=key();auth.provision(user,i==0,"S5",kp.getPublic());
            privateKeys.put(user,kp.getPrivate());
            var ticket=Federation.assertion(user,auth.challenge(user),"LOGIN",t.now+30_000,kp,issuer.getPrivate());
            tokens.put(user,federation.login(ticket));
        }
        scores.println("sid,n,case,policy,ground_present,headcount,receipts,room,matched,audit,initial_checks,checked,review_calls,mode_end,supported,manual,absent,wrong_positive,wrong_absence,unresolved,unchecked_proxy,duplicate,finalized");
        detail.println("sid,student,present,udp_delivered,room_delivered,checked,verdict,recorded_local");
    }
    Map<String,String> post(String user,String url,Map<String,String> f){return api.call(tokens.get(user),"POST",url,f);}
    Map<String,String> gv(String op,Map<String,String> f){return post(teacher,base+"/"+op,f);}
    Map<String,String> get(String op){return api.call(tokens.get(teacher),"GET",base+op,Map.of());}
    Wire.Msg udp(byte[] data,Map<String,String> grant)throws Exception{
        socket.send(new DatagramPacket(data,data.length));var p=new DatagramPacket(new byte[72],72);socket.receive(p);
        var reply=Wire.open(Check.bytes(grant,"down"),Arrays.copyOf(p.getData(),p.getLength()),2);
        if(reply==null||!Arrays.equals(reply.tid,Check.bytes(grant,"tid"))||
            !Arrays.equals(reply.rid,Wire.open(Check.bytes(grant,"up"),data,1).rid))throw new AssertionError("ACK");
        return reply;
    }
    void attend(Fact f,boolean roomOn,String qr,boolean loseResponse)throws Exception{
        String id=f.who;
        if(f.submit){
            var grant=post(id,base+"/admit",Map.of("qr",qr));
            byte[] data=Check.packet(grant);
            var first=udp(data,grant);
            if(first.status!=Wire.RECORDED||first.at!=t.now)throw new AssertionError("first commit");
            if(loseResponse){
                // The harness discards the first response, then reuses the same ciphertext.
                t.now+=1000;var replay=udp(data,grant);
                if(replay.status!=Wire.ALREADY_RECORDED||replay.at!=first.at)throw new AssertionError("ACK time");
            }
        }
        if(roomOn&&f.nearby){
            var ch=post(id,extra+"/nonce",Map.of());
            Map<String,String> proof;
            if(f.relayed){
                // The legitimate signature and a room observation both exist, but on opposite ends.
                String nonce=ch.get("nonce");
                byte[] holder=sign(privateKeys.get(id),Room.deviceBody(room.name,nonce));
                byte[] observed=room.exchange(Room.commitment(nonce,holder));
                proof=Map.of("nonce",nonce,"signature",enc(holder),"roomSig",enc(observed));
            }else proof=room.respond(ch,privateKeys.get(id));
            post(id,extra+"/presence",proof);
        }
    }
    void sendBatch(Set<String> selection,List<Fact> facts,boolean disputed){
        var direct=new StringJoiner(",");var manual=new StringJoiner(",");var absent=new StringJoiner(",");
        for(Fact f:facts)if(selection.contains(f.who)){
            if(!f.present)absent.add(f.who);
            else if(f.submit)direct.add(f.who);
            else if(!disputed)manual.add(f.who);
            else gv("review",Map.of("student",f.who,"decision","PENDING","seen","no","pin","","reason","Card unavailable",
                "version",get("").get("version")));
        }
        if(direct.length()+manual.length()+absent.length()>0)
            gv("batch",Map.of("direct",direct.toString(),"manual",manual.toString(),"absent",absent.toString(),
                "reason","Checked person in simulation","version",get("").get("version"),"confirm",sid));
    }
    void perform(int n,Case kind,String policy)throws Exception{
        var facts=truth(kind,n);
        boolean assisted=policy.equals("ASSISTED");
        boolean visitor=kind==Case.RELAY_VISITOR||kind==Case.LOAN_VISITOR;
        int actual=(int)facts.stream().filter(Fact::present).count(),head=actual+(visitor?1:0);
        sid="LAB"+(++round);base="/sessions/"+sid;extra="/campus/"+sid;
        var roster=facts.stream().map(Fact::who).toList();
        api.slot(sid,"HK1","S5",teacher,t.now,600,room.name,room.publicKey(),roster);
        post(teacher,extra+"/open",Map.of("mode",policy));
        var qr=get("/project").get("qr");
        for(var f:facts)attend(f,assisted,qr,kind==Case.ACK_LOST&&f.who.equals("SV"+n));
        t.now+=50;gv("close",Map.of());
        var summary=get("/summary");
        int receipts=Integer.parseInt(summary.get("received")),witnesses=Integer.parseInt(summary.get("room"));
        int expected=(int)facts.stream().filter(Fact::submit).count();
        int k=Math.min(receipts,n/5);
        Map<String,String> split=assisted?gv("triage",Map.of("headcount",""+head,"trusted",kind==Case.UNTRUSTED?"no":"yes",
            "version",summary.get("version"))):gv("sample",Map.of("headcount",""+head,"size",""+k));
        Set<String> chosen=new LinkedHashSet<>();
        if(split.get("mode").equals("FULL"))chosen.addAll(roster);
        else if(!split.get("sample").isBlank())chosen.addAll(Arrays.asList(split.get("sample").split(",")));
        int initial=chosen.size(),calls=1;
        sendBatch(chosen,facts,kind==Case.DISPUTED);
        var after=get("/summary");
        if(after.get("mode").equals("FULL")&&chosen.size()<n){
            Set<String> rest=new LinkedHashSet<>(roster);rest.removeAll(chosen);
            sendBatch(rest,facts,kind==Case.DISPUTED);calls++;chosen.addAll(rest);
        }
        if(visitor&&chosen.contains("SV"+n)){
            gv("recount",Map.of("headcount",""+actual,"reason","Visitor excluded after identity check",
                     "version",get("").get("version")));
        }
        boolean sealed;
        try{gv("finalize",Map.of("version",get("").get("version"),"confirm",sid));sealed=true;}
        catch(Reject e){if(e.code!=409)throw e;sealed=false;}
        var board=get("");
        int wrong=0,denied=0,unknown=0,uncheckedProxy=0,supported=0,manual=0,absent=0,duplicates=0;
        var rows=new HashMap<String,String[]>();
        for(String row:board.get("rows").split("\r\n")){
            if(row.startsWith("sid,"))continue;
            var a=row.split(",",5);
            if(rows.put(a[1],a)!=null)duplicates++;
        }
        for(Fact f:facts){
            var row=rows.get(f.who);
            String decision=row[3];
            if(f.submit==row[2].isBlank())throw new AssertionError("timestamp changed "+sid);
            switch(decision){
                case "SUPPORTED","MANUAL","VERIFIED","DIRECT" -> {
                    if(!f.present)wrong++;
                    if(decision.equals("SUPPORTED"))supported++;
                    if(decision.equals("MANUAL"))manual++;
                }
                case "ABSENT" -> { if(f.present)denied++; absent++; }
                default -> {unknown++;if(!f.present&&decision.equals("UNCHECKED"))uncheckedProxy++;}
            }
            detail.println(String.join(",",sid,f.who,""+f.present,""+f.submit,""+(assisted&&f.nearby),
                    ""+chosen.contains(f.who),decision,row[2]));
        }
        if(kind==Case.DISPUTED)calls++;
        scores.println(String.join(",",sid,""+n,kind.name(),policy,""+actual,""+head,""+receipts,""+witnesses,
                split.getOrDefault("matched",""),split.getOrDefault("audit",""+k),""+initial,""+chosen.size(),""+calls,
                board.get("mode"),""+supported,""+manual,""+absent,""+wrong,""+denied,""+unknown,
                ""+uncheckedProxy,""+duplicates,""+sealed));
        boolean expectedFailure=visitor&&assisted&&!chosen.contains("SV"+n);
        check(sid+" "+n+" "+kind+" "+policy+" inspected="+chosen.size()+" incorrect="+wrong+" unresolved="+unknown,
            receipts==expected&&duplicates==0&&rows.size()==n&&denied==0&&wrong==(expectedFailure?1:0)
            &&(!policy.equals("FULL")||chosen.size()==n)&&(!assisted||kind==Case.DISPUTED||unknown==0)
            &&(sealed==(kind!=Case.DISPUTED))&&(!assisted||switch(kind){
                case CLEAN,ACK_LOST -> chosen.size()==3;
                case SHARE,NO_ROOM,NEITHER,NO_UDP,DISPUTED -> chosen.size()==4;
                case SWAP -> chosen.size()==5;
                case RELAY,LOAN,OUTAGE,UNTRUSTED -> chosen.size()==n;
                case RELAY_VISITOR,LOAN_VISITOR -> true;
            }));
        t.now+=50;
    }
    @Override public void close()throws Exception{
        detail.close();scores.close();socket.close();host.close();room.close();book.close();
        try(var children=Files.list(dir)){for(var f:children.toList())Files.delete(f);}Files.delete(dir);
    }
    public static void main(String[] args)throws Exception{
        try(var lab=new CohortTest()){
            for(int n:List.of(40,100,107,150))
                for(var c:Case.values())for(String mode:List.of("SAMPLE","FULL","ASSISTED"))lab.perform(n,c,mode);
        }
        System.out.println("PASS cohort "+count);
    }
}
