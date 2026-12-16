package ltm;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Synthetic sessions on loopback. Timestamps come from a controlled business clock. */
public final class RecoveryCheck {
    private static final List<String> log=new ArrayList<>();
    private static final Path dir=Path.of("recovery");
    private static void ok(boolean condition,String label) {
        if(!condition)throw new AssertionError(label);
        log.add("OK "+(log.size()+1)+" "+label);
    }
    private static void expect(int status,Runnable task,String label){
        try{task.run();}catch(Reject rejected){ok(rejected.code==status,label+" ("+status+")");return;}
        throw new AssertionError(label);
    }
    private static void planCases(){
        var me=new HashMap<>(Map.of("student","SV107","sid","C107R","at","0","state","OPEN","decision","NO_RECORD"));
        String sid="C107R",sv="SV107";
        ok(RecoveryPlan.next(null,sid,sv,100,100,false)==RecoveryPlan.READ_AGAIN,"no HTTPS response stays unknown");
        ok(RecoveryPlan.next(me,"C107F",sv,100,100,false)==RecoveryPlan.READ_AGAIN,"different session is not a decision");
        ok(RecoveryPlan.next(me,sid,"SV01",100,100,false)==RecoveryPlan.READ_AGAIN,"account switch discards the old response");
        ok(RecoveryPlan.next(me,sid,sv,99,100,false)==RecoveryPlan.WAIT,"do not obtain two active tickets");
        ok(RecoveryPlan.next(me,sid,sv,100,100,false)==RecoveryPlan.ASK,"ask the user for a new check-in only after expiry");
        ok(RecoveryPlan.next(me,sid,sv,101,100,true)==RecoveryPlan.CONTACT_TEACHER,"one extra opportunity at most");
        me.put("at","123");
        ok(RecoveryPlan.next(me,sid,sv,101,100,true)==RecoveryPlan.RECEIPT,"a recovered receipt takes precedence");
        me.put("state","REVIEW");me.put("at","0");
        ok(RecoveryPlan.next(me,sid,sv,101,100,false)==RecoveryPlan.CONTACT_TEACHER,"cannot reopen the recording window");
        me.put("state","FINAL");
        ok(RecoveryPlan.next(me,sid,sv,101,100,false)==RecoveryPlan.FINAL_RESULT,"final result is read-only");
        me.put("state","OPEN");me.put("at","?");
        ok(RecoveryPlan.next(me,sid,sv,101,100,false)==RecoveryPlan.READ_AGAIN,"invalid timestamp never becomes a receipt");
        me.put("at","0");me.put("decision","PENDING");
        ok(RecoveryPlan.next(me,sid,sv,101,100,false)==RecoveryPlan.READ_AGAIN,"inconsistent state stays unknown");
    }
    // Each case creates its own 107-row session. X has two opposing errors.
    private enum Case { C107L, C107R, C107F, C107X, C107A, C107C }
    static final List<String> results=new ArrayList<>(List.of(
            "session,roster,people,first_observation,before_receipts,new_ticket,after_receipts,mode_after_sample,final_mode,reviews,verified,manual,absent,unchecked,student107,student107_time,student106"));
    private record Outcome(String initial,String mode,int reviews,int verified,int manual,int absent){}
    private static Outcome review(Case name,Client gv,List<Client> users,Client target,int after,int present){
        String sid=name.name(),path="/sessions/"+sid;
        boolean opposingErrors=name==Case.C107X,ack=name==Case.C107A;
        var sample=gv.post(path+"/sample","size","21","headcount",""+present);
        String initial=sample.get("mode");
        ok(initial.equals(opposingErrors||ack||name==Case.C107R?"SAMPLE":"FULL"),sid+" initial review mode");
        Set<String> picked=Set.of(sample.get("sample").split(","));
        ok(picked.size()==21,sid+" fixed sample size");
        String mode=initial;
        int reviews=0;
        if(opposingErrors){
            target.post(path+"/appeal");
            var open=gv.get(path);
            expect(409,()->gv.post(path+"/finalize","confirm",sid,"version",open.get("version")),sid+" unresolved claim");
            mode=gv.post(path+"/review","student","SV107","decision","MANUAL","seen","yes",
                    "pin","","reason","Đã kiểm người và thẻ","version",open.get("version")).get("mode");
            reviews++;
            ok("FULL".equals(mode),sid+" verified missing student forces FULL despite matching totals");
        }
        String version=gv.get(path).get("version");
        int verified=0,manual=opposingErrors?1:0,absent=0;
        for(int i=0;i<107;i++){
            String id=Load.sv(i);
            if((opposingErrors&&i==106)||(!"FULL".equals(mode)&&!picked.contains(id)))continue;
            String pin="",decision,why;
            if(opposingErrors&&i==105){
                decision="ABSENT";why="Đối chiếu tại chỗ và xác nhận vắng";absent++;
            }else if(i==106&&after==106){
                decision="MANUAL";why="Kiểm thẻ khi thiếu biên nhận";manual++;
            }else{
                decision="VERIFIED";why="Thẻ và mã khớp";verified++;
                pin=(i==106?target:users.get(i)).post(path+"/proof").get("pin");
            }
            var response=gv.post(path+"/review","student",id,"decision",decision,"pin",pin,
                    "seen",decision.equals("ABSENT")?"no":"yes","reason",why,"version",version);
            version=response.get("version");reviews++;
            Demo.ensure(mode.equals(response.get("mode")),"unexpected change in review mode");
        }
        ok(reviews==("FULL".equals(mode)?107:21)&&verified+manual+absent==reviews,sid+" required decisions preserved");
        ok("FINAL".equals(gv.post(path+"/finalize","confirm",sid,"version",version).get("state")),sid+" finalized");
        return new Outcome(initial,mode,reviews,verified,manual,absent);
    }

    static void run(Case name,Check.Time clock,Host host,Client gv,List<Client> users,
                    Load.Identity last,ExecutorService pool)throws Exception{
        String sid=name.name(),path="/sessions/"+sid;
        boolean opposingErrors=name==Case.C107X,strict=name==Case.C107F,ack=name==Case.C107A;
        boolean recover=name==Case.C107R||strict;
        int present=opposingErrors?106:107;
        long start=clock.now;
        StringJoiner roster=new StringJoiner(",");
        for(int i=0;i<107;i++)roster.add(Load.sv(i));
        gv.post("/sessions","sid",sid,"students",roster.toString(),"seconds","60","mode",strict?"FULL":"SAMPLE");
        String code=gv.get(path+"/code").get("code");
        var sent=new ArrayList<Future<Client.Result>>();
        // X: the 106th account has a valid login and a receipt even though the ground truth says absent.
        for(Client c:users)sent.add(pool.submit(()->c.send(sid,c.post(path+"/tickets","code",code))));
        for(var f:sent)Demo.ensure(f.get(20,TimeUnit.SECONDS).at==start,"initial receipt missing");
        ok("106".equals(gv.get(path).get("logged")),sid+" initial rows");
        try(var relay=new Relay(host,ack?Relay.Case.ACK_BLACKOUT:Relay.Case.NO_UDP)){
            Client target=new Client("127.0.0.1",host.http(),relay.port(),host.certificate());
            target.login(last.id(),last.pass(),last.keys().getPrivate());
            var grant=target.post(path+"/tickets","code",code);
            long expiry=Long.parseLong(grant.get("expires"));
            var first=target.send(sid,grant);
            ok(first.sends==3&&relay.requests==3&&relay.sameBytes&&
                    first.status.equals(ack?"FOUND_HTTPS":"NEEDS_REVIEW"),sid+" bounded attempts and HTTPS reconciliation");
            int before=Integer.parseInt(gv.get(path).get("logged"));
            ok(before==(ack?107:106),sid+" board before intervention");
            clock.now=start+8000;
            var row=target.get(path+"/me");
            ok(RecoveryPlan.next(row,sid,last.id(),clock.now,expiry,false)==
                    (ack?RecoveryPlan.RECEIPT:RecoveryPlan.WAIT),sid+" no overlapping grants");
            expect(409,()->target.post(path+"/tickets","code",code),sid+" no grant for existing receipt or unexpired ticket");
            if(recover||name==Case.C107C){
                // A later explicit request, not a fourth transmission of the original datagram.
                clock.now=start+31_000;
                var fresh=target.get(path+"/me");
                ok(RecoveryPlan.next(fresh,sid,last.id(),clock.now,expiry,false)==RecoveryPlan.ASK,sid+" still open at second read");
                String newCode=gv.get(path+"/code").get("code");
                ok(!newCode.equals(code),sid+" new classroom code");
                if(name==Case.C107C){
                    gv.post(path+"/close");
                    expect(409,()->target.post(path+"/tickets","code",newCode),sid+" early close beats a stale UI prompt");
                }else{
                    expect(403,()->target.post(path+"/tickets","code",code),sid+" previous code is refused");
                    relay.resumeUdp();
                    var next=target.post(path+"/tickets","code",newCode);
                    ok(!grant.get("tid").equals(next.get("tid")),sid+" fresh grant");
                    var second=target.send(sid,next);
                    ok(second.at==start+31_000&&"RECORDED".equals(second.status)&&second.sends==1,sid+" recorded after recovery without backdating");
                    ok(RecoveryPlan.next(target.get(path+"/me"),sid,last.id(),clock.now,expiry,true)==RecoveryPlan.RECEIPT,sid+" previous request is not replayed");
                }
            }
            clock.now=start+60_000;
            var board=gv.get(path);
            int after=Integer.parseInt(board.get("logged"));
            ok(after==(recover||ack?107:106)&&"REVIEW".equals(board.get("state")),sid+" state after deadline");
            expect(409,()->target.post(path+"/tickets","code",code),sid+" no late grant");
            Outcome counts=review(name,gv,users,target,after,present);
            String csv=gv.get(path+"/export").get("csv");
            var lines=csv.lines().skip(1).map(x->x.split(",",-1)).toList();
            String[] targetRow=lines.stream().filter(x->x[1].equals("SV107")).findFirst().orElseThrow();
            String[] other=lines.stream().filter(x->x[1].equals("SV106")).findFirst().orElseThrow();
            long unchecked=lines.stream().filter(x->"UNCHECKED".equals(x[3])).count();
            ok(lines.size()==107&&lines.stream().map(x->x[1]).distinct().count()==107&&
                    unchecked==107-counts.reviews&&lines.stream().filter(x->!x[2].isEmpty()).count()==after,sid+" no duplicate or fabricated time");
            ok(after==107?!targetRow[2].isEmpty():"MANUAL".equals(targetRow[3])&&targetRow[2].isEmpty(),
                    sid+" missing, recovered or original time preserved");
            if(opposingErrors)ok("ABSENT".equals(other[3])&&!other[2].isEmpty()&&counts.manual==1&&counts.absent==1&&counts.verified==105,
                    sid+" opposing errors corrected against synthetic ground truth");
            if(strict)ok("FULL".equals(counts.mode)&&counts.verified==107,sid+" preset FULL never downgraded");
            Files.writeString(dir.resolve(sid+".csv"),csv);
            results.add(String.join(",",sid,"107",""+present,first.status,""+before,recover?"1":"0",""+after,counts.initial,
                    counts.mode,""+counts.reviews,""+counts.verified,""+counts.manual,""+counts.absent,""+unchecked,targetRow[3],targetRow[2],other[3]));
            System.out.println(results.getLast());
        }
        clock.now+=1000;
    }
    public static void main(String[] args)throws Exception{
        planCases();
        Files.createDirectories(dir);
        var folder=Files.createTempDirectory("ltm-recover-");
        var clock=new Check.Time();var auth=new Auth(clock);
        try(var book=new Book(folder.resolve("recover"),UUID.randomUUID().toString(),auth,clock,150);
            var host=new Host(book,auth,folder);var pool=Executors.newFixedThreadPool(5)){
            var teacher=Load.Identity.make("gv5",true);teacher.enroll(auth);
            Client gv=teacher.connect(host);
            var jobs=new ArrayList<Future<Client>>();
            for(int i=0;i<106;i++){
                var who=Load.Identity.make(Load.sv(i),false);
                jobs.add(pool.submit(()->{who.enroll(auth);return who.connect(host);}));
            }
            var users=new ArrayList<Client>();
            for(var job:jobs)users.add(job.get(120,TimeUnit.SECONDS));
            var last=Load.Identity.make("SV107",false);last.enroll(auth);
            for(Case scenario:Case.values())run(scenario,clock,host,gv,users,last,pool);
        }finally{
            try(var files=Files.list(folder)){for(Path f:files.toList())Files.delete(f);}
            Files.delete(folder);
        }
        log.add("PASS "+log.size()+" recovery");
        Files.write(dir.resolve("checks.txt"),log);
        Files.write(dir.resolve("paths.csv"),results);
        System.out.println(log.getLast());
    }
}
