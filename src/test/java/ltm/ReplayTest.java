package ltm;

import static ltm.ClassFixture.*;
import static ltm.Check.*;
import static ltm.Federation.*;
import java.io.*;
import java.time.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/**
 * Rebuild the original eight rosters and receipt times. They did NOT log biometric
 * or enterprise Wi-Fi data. Those two inputs are explicit counterfactual assumptions.
 * Only the fixture and scorer below know the truth labels. Neither passes a truth
 * flag, a scenario name or an expected verdict to Classroom/Book.
 */
public final class ReplayTest {
    record Old(String id,boolean present,boolean delivered,boolean checked,String verdict,String time){}
    record Original(String sid,String kind,int n,List<Old> rows){}
    record Action(String id,boolean send,boolean canUnlock,boolean online,boolean backOnline,int measuredX){}
    record Scenario(String sid,String kind,List<Action> inputs,Set<String> away,boolean recover){}
    static final long BASE=1797210000000L;
    static List<Original> read()throws Exception{
        var folder=Path.of(System.getProperty("lab.root"),"src","test","resources");
        var selected=new LinkedHashMap<String,Original>();
        for(String row:Files.readAllLines(folder.resolve("cohorts.csv")).subList(1,169)){
            var f=row.split(",",-1);
            if(f[3].equals("ASSISTED")&&f[17].equals("1")){
                if(!Set.of("LOAN_VISITOR","RELAY_VISITOR").contains(f[2])||!f[1].equals(f[5])||!f[1].equals(f[6])
                    ||!f[1].equals(f[7])||!f[11].equals("3"))throw new AssertionError(row);
                selected.put(f[0],new Original(f[0],f[2],Integer.parseInt(f[1]),new ArrayList<>()));
            }
        }
        int n=0;
        try(var src=new BufferedReader(new InputStreamReader(new GZIPInputStream(
                Files.newInputStream(folder.resolve("ground-truth.csv.gz"))),StandardCharsets.UTF_8))){
            src.readLine();String row;
            while((row=src.readLine())!=null){
                n++;var f=row.split(",",-1);
                var group=selected.get(f[0]);if(group==null)continue;
                if(!f[4].equals("true"))throw new AssertionError("room was not observed");
                group.rows.add(new Old(f[1],Boolean.parseBoolean(f[2]),Boolean.parseBoolean(f[3]),Boolean.parseBoolean(f[5]),f[6],f[7]));
            }
        }
        check("read full original data and selected wrong positives",n==16674&&selected.size()==8&&
            selected.keySet().equals(Set.of("LAB36","LAB39","LAB78","LAB81","LAB120","LAB123","LAB162","LAB165")));
        return new ArrayList<>(selected.values());
    }
    private static Scenario reconstruct(Original x){
        var actions=new ArrayList<Action>();Set<String> away=new HashSet<>();
        for(Old r:x.rows){
            if(!r.present)away.add(r.id);
            // Relay: remote phone owner can use the signing key, their phone is not on classroom Wi-Fi.
            // Loan: the enrolled phone is in the classroom, its borrower cannot use the per-use key.
            boolean unlocked=r.present||x.kind.equals("RELAY_VISITOR");
            boolean connected=r.present||x.kind.equals("LOAN_VISITOR");
            actions.add(new Action(r.id,r.delivered,unlocked,connected,false,600));
        }
        check(x.sid+" matches original roster, one proxy and three checks",away.size()==1&&x.rows.size()==x.n&&
            x.rows.stream().filter(Old::checked).count()==3&&x.rows.stream().filter(s->!s.present&&s.verdict.equals("SUPPORTED")).count()==1&&
            x.rows.stream().map(Old::time).distinct().count()==1&&actions.stream().allMatch(Action::send));
        Collections.shuffle(actions,new Random(5429L+x.n));
        return new Scenario(x.sid,x.kind,actions,away,false);
    }
    static Scenario control(String sid,String kind,int n,int seed){
        Set<String> away=new HashSet<>();List<Action> actions=new ArrayList<>();
        List<String> roster=new ArrayList<>();for(int i=1;i<=n;i++)roster.add("SV"+i);
        Collections.shuffle(roster,new Random(seed));
        for(int j=0;j<n;j++){
            String id=roster.get(j);
            boolean unlock=true,net=true,send=true,missing=false;
            switch(kind){
                case "CLEAN" -> {}
                case "RANDOM_RELAY" -> {if(j==0){missing=true;net=false;}}
                case "RANDOM_LOAN" -> {if(j==0){missing=true;unlock=false;}}
                case "FOUR_MIXED" -> {if(j<4){missing=true;if(j%2==0)unlock=false;else net=false;}}
                case "WEAK_AND_FRAUD" -> {
                    if(j==0){missing=true;net=false;}
                    if(j==1){missing=true;unlock=false;}
                    if(j>=2&&j<7)net=false;
                    if(j==7)unlock=false;
                }
                case "NO_PHONE" -> {if(j==0)send=false;}
                case "NO_STRONG_AUTH" -> {if(j<8)unlock=false;}
                case "OUTAGE_RECOVERS","OUTAGE_CONTINUES" -> net=false;
                case "RELAY_IN_OVERLAP","SHARED_BIOMETRIC" -> missing=j==0;
                default -> throw new AssertionError(kind);
            }
            if(missing)away.add(id);
            boolean back=kind.equals("OUTAGE_RECOVERS")||kind.equals("WEAK_AND_FRAUD")&&j>=2&&j<7;
            // New synthetic measurement on F3. The old replay had no coordinates.
            // In the overlap case one disk is in the corridor, despite its valid AP association.
            int x=kind.equals("RELAY_IN_OVERLAP")&&j==0 ? 1450 : 600;
            actions.add(new Action(id,send,unlock,net,back,x));
        }
        Collections.shuffle(actions,new Random(seed+1));
        return new Scenario(sid,kind,actions,away,kind.equals("OUTAGE_RECOVERS")||kind.equals("WEAK_AND_FRAUD"));
    }
    record Result(int initial,int pending,int wrong,int held,int missed,int support,int newTime,int duplicates,
                  int receiptOnly,int onlyUnlock,int onlyWifi,int manual,int finalWrong,int finalMissed,boolean sealed){}
    record Signal(boolean receipt,boolean unlock,boolean wifi){}
    private static Signal exercise(ClassFixture lab,String sid,String qr,Action a,boolean outage){
        String user=a.id;
        if(!a.send)return new Signal(false,false,false);
        lab.record(user,sid,qr);
        if(a.online){
            lab.associate(user,AREA,lab.t.now);
            lab.fixes.put(lab.phones.get(user).cert(),location("F3",a.measuredX,500,100,lab.t.now));
        }
        else if(!outage&&!a.backOnline)lab.associate(user,"B204",lab.t.now);
        var p=lab.probe(user,sid);
        boolean signed=false;
        if(a.canUnlock){
            var proof=lab.signUse(user,p);
            signed=verify(lab.phones.get(user).use().getPublic(),Classroom.useMessage(user,p),dec(proof.get("signature")));
            lab.confirm(user,sid,proof);
        }
        var phone=lab.phones.get(user);
        var w=lab.source.read(phone.cert(),p.get("nonce"));
        boolean seen=w!=null&&w.cert().equals(phone.cert())&&w.area().equals(AREA)&&w.observed()==lab.t.now&&
            verify(lab.network.getPublic(),Classroom.networkMessage(p.get("nonce"),w.cert(),w.area(),w.observed()),w.signature());
        return new Signal(true,signed,seen);
    }
    static Map<String,String[]> snapshot(ClassFixture lab,String sid){
        var rows=new HashMap<String,String[]>();
        for(String row:lab.get(GV,sid,"").get("rows").split("\r\n")){
            if(row.startsWith("sid,"))continue;
            var a=row.split(",",5);
            if(rows.put(a[1],a)!=null)throw new AssertionError("duplicate "+sid);
        }
        return rows;
    }
    static Set<String> queue(ClassFixture lab,String sid){
        String ids=lab.get(GV,sid,"exceptions").get("ids");
        return ids.isEmpty()?Set.of():Set.of(ids.split(","));
    }
    private static Result run(ClassFixture lab,Scenario x,PrintWriter detail,PrintWriter results,String expectedTime){
        String sid=x.sid;
        lab.associations.clear();
        var actions=x.inputs;
        String qr=lab.open(sid,actions.stream().map(Action::id).toList());
        var signals=new HashMap<String,Signal>();
        for(Action a:actions)signals.put(a.id,exercise(lab,sid,qr,a,x.kind.startsWith("OUTAGE_")));
        var before=snapshot(lab,sid);
        if(before.size()!=actions.size()||signals.size()!=actions.size())throw new AssertionError("roster");
        int wrongReceipt=0,wrongKey=0,wrongNet=0;
        for(String id:x.away){
            var s=signals.get(id);
            if(s.receipt)wrongReceipt++;
            if(s.receipt&&s.unlock)wrongKey++;
            if(s.receipt&&s.wifi)wrongNet++;
        }
        lab.teach(sid,"close",Map.of());
        Set<String> first=queue(lab,sid);
        if(x.recover){
            lab.t.now+=20_000;
            lab.teach(sid,"retry",Map.of("version",lab.version(sid)));
            // Only phones that have reconnected and can actually unlock answer the new probe.
            for(var a:actions)if(first.contains(a.id)&&a.canUnlock&&a.send){
                if(a.backOnline)lab.associate(a.id,AREA,lab.t.now);
                lab.confirm(a.id,sid,lab.signUse(a.id,lab.probe(a.id,sid)));
            }
        }
        var pending=queue(lab,sid);
        int wrong=0,held=0,falseAbsent=0,supported=0,changed=0;
        var after=snapshot(lab,sid);
        for(Action a:actions){
            boolean present=!x.away.contains(a.id);
            var r=after.get(a.id);
            if(!before.get(a.id)[2].equals(r[2])||a.send&&!r[2].equals(expectedTime)||!a.send&&!r[2].isEmpty())changed++;
            boolean accept=r[3].equals("SUPPORTED");
            if(accept==pending.contains(a.id))throw new AssertionError("exception mismatch "+a.id);
            if(accept)supported++;
            if(accept&&!present)wrong++;
            if(r[3].equals("ABSENT")&&present)falseAbsent++;
            if(pending.contains(a.id)&&present)held++;
            Signal input=signals.get(a.id);
            detail.println(String.join(",",sid,a.id,""+present,""+input.receipt,""+input.unlock,""+input.wifi,
                    before.get(a.id)[3],r[3],r[2],""+pending.contains(a.id)));
        }
        // Stop scoring automation BEFORE any teacher has access to truth.
        if(!pending.isEmpty()){
            try{lab.finish(sid);throw new AssertionError("premature FINAL");}
            catch(Reject ex){if(ex.code!=409)throw ex;}
        }
        // Assume a perfect teacher only on the individual rows explicitly presented.
        // Deliberately leave an ongoing whole-site outage unsealed.
        boolean defer=x.kind.equals("OUTAGE_CONTINUES");
        int manual=0;
        if(!defer){
            for(String id:pending){
                String verdict=x.away.contains(id)?"ABSENT":after.get(id)[2].isEmpty()?"MANUAL":"DIRECT";
                lab.decide(sid,id,verdict,"Identity checked by teacher simulator");manual++;
            }
            lab.finish(sid);
        }
        boolean sealed=lab.get(GV,sid,"").get("state").equals("FINAL");
        var closed=snapshot(lab,sid);
        if(closed.size()!=actions.size()||defer==sealed)throw new AssertionError("seal mismatch");
        int finalWrong=0,finalMissed=0;
        for(var a:actions){
            var r=closed.get(a.id);
            if(!after.get(a.id)[2].equals(r[2]))changed++;
            if(x.away.contains(a.id)&&Set.of("DIRECT","SUPPORTED","MANUAL").contains(r[3]))finalWrong++;
            if(!x.away.contains(a.id)&&r[3].equals("ABSENT"))finalMissed++;
        }
        var v=new Result(first.size(),pending.size(),wrong,held,falseAbsent,supported,changed,0,
                wrongReceipt,wrongKey,wrongNet,manual,finalWrong,finalMissed,sealed);
        results.println(String.join(",",sid,x.kind,""+actions.size(),""+x.away.size(),""+wrongReceipt,""+wrongKey,""+wrongNet,
            ""+wrong,""+first.size(),""+pending.size(),""+held,""+falseAbsent,""+supported,""+changed,"0",
            ""+manual,""+finalWrong,""+finalMissed,""+sealed));
        if(changed!=0||falseAbsent!=0||finalMissed!=0||wrong!=finalWrong)throw new AssertionError("integrity "+sid);
        return v;
    }
    public static void main(String[] args)throws Exception{
        var original=read();
        try(var lab=new ClassFixture(150);
            var results=new PrintWriter("replay.csv",StandardCharsets.UTF_8);
            var detail=new PrintWriter(new GZIPOutputStream(Files.newOutputStream(Path.of("signals.csv.gz"))))){
            results.println("sid,scenario,n,proxy,wrong_receipt_only,wrong_per_use_only,wrong_wifi_only,wrong_both,initial_pending,pending_before_manual,legitimate_held,wrong_absence,supported,time_changes,duplicates,teacher_rows,final_wrong,final_absence_error,finalized");
            detail.println("sid,student,truth_present,receipt,per_use_simulated,network_match_simulated,decision_initial,decision_before_manual,receipt_time,exception");
            int n=0,auto=0,total=0,keyOnly=0,networkOnly=0;
            for(var x:original){
                String time=x.rows.getFirst().time;
                lab.t.now=BASE+Duration.between(LocalTime.of(8,0),LocalTime.parse(time)).toMillis();
                Result v=run(lab,reconstruct(x),detail,results,time);
                check(x.sid+" only the individual case is held",v.pending==1&&v.held==0&&v.wrong==0&&v.support==x.n-1&&
                    v.manual==1&&v.finalWrong==0&&v.sealed);
                total+=x.n;n+=v.manual;auto+=v.support;keyOnly+=v.onlyUnlock;networkOnly+=v.onlyWifi;
            }
            check("two distinct failure mechanisms",n==8&&auto==786&&total==794&&keyOnly==4&&networkOnly==4);
            int i=0;
            for(int size:new int[]{40,100,107,150})for(String scenario:List.of("CLEAN","RANDOM_RELAY","RANDOM_LOAN","FOUR_MIXED")){
                var test=control("CTRL"+(++i),scenario,size,67411+i);
                lab.t.now+=1_000;
                var v=run(lab,test,detail,results,csvTime(lab.t.now));
                check(test.sid+" "+scenario+" n="+size,v.held==0&&v.wrong==0&&v.manual==test.away.size()&&v.sealed);
            }
            for(String scenario:List.of("WEAK_AND_FRAUD","NO_PHONE","NO_STRONG_AUTH","OUTAGE_RECOVERS","OUTAGE_CONTINUES",
                    "RELAY_IN_OVERLAP","SHARED_BIOMETRIC")){
                var test=control("CTRL"+(++i),scenario,100,67341+i);
                lab.t.now+=1_000;
                var v=run(lab,test,detail,results,csvTime(lab.t.now));
                boolean expected=switch(scenario){
                    case "WEAK_AND_FRAUD" -> v.initial==8&&v.held==1&&v.manual==3&&v.wrong==0&&v.sealed;
                    case "NO_PHONE" -> v.held==1&&v.manual==1&&v.sealed;
                    case "NO_STRONG_AUTH" -> v.held==8&&v.manual==8&&v.sealed;
                    case "OUTAGE_RECOVERS" -> v.initial==100&&v.manual==0&&v.support==100&&v.sealed;
                    case "OUTAGE_CONTINUES" -> v.pending==100&&v.held==100&&v.manual==0&&!v.sealed;
                    case "RELAY_IN_OVERLAP" -> v.wrong==0&&v.manual==1&&v.held==0&&v.support==99&&v.sealed;
                    case "SHARED_BIOMETRIC" -> v.wrong==1&&v.manual==0&&v.finalWrong==1&&v.sealed;
                    default -> false;
                };
                check(test.sid+" "+scenario+" manual="+v.manual+" held="+v.held+" wrong="+v.wrong+" final="+v.sealed,expected);
            }
            if(results.checkError()||detail.checkError())throw new IOException("writing results");
            System.out.printf("PASS replay %d checks, 8 reconstructions and %d controls. Shared biometric still passes.%n",count,i);
        }
    }
    static String csvTime(long at){
        return Instant.ofEpochMilli(at).atOffset(ZoneOffset.ofHours(7))
           .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss.SSS",Locale.ROOT));
    }
}
