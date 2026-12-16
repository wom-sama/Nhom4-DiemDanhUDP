package ltm;

import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalTime;
import java.util.*;
import static ltm.Check.*;
import static ltm.ClassFixture.*;
import static ltm.ReplayTest.*;

/**
 * Run both TLS hops and actual UDP on loopback. Old CSV times drive the business clock.
 * The driver, not either endpoint, supplies counterfactual phone and access point inputs.
 * No use of this fixture as proof of physical presence.
 */
public final class RoundTripTest {
    enum Phase { BASE,LATE,REVIEW }
    private record Outcome(int ack,int lookups,int before,int todo,int unresolvedHonest,int wrong,int wrongTime,int repeats){}
    private static Client client(Host h)throws Exception {
        return new Client("127.0.0.1",h.http(),h.port(),h.certificate());
    }
    private static Client signedIn(Host h, ClassFixture f, String id)throws Exception {
        var c=client(h);
        String nonce=c.post("/challenge","user",id).get("nonce");
        c.federate(Federation.assertion(id,nonce,"LOGIN",f.t.now+30000,
                f.phones.get(id).login(),f.issuer.getPrivate()));
        return c;
    }
    private static String confirm(Client c,String url,Map<String,String> proof) {
        return c.post(url+"/confirm","nonce",proof.get("nonce"),"signature",proof.get("signature")).get("decision");
    }
    private static Set<String> list(Map<String,String> response) {
        String ids=response.get("ids");
        return ids.isEmpty()?Set.of():Set.of(ids.split(","));
    }
    private static void must(boolean ok,String detail){
        if(!ok)throw new AssertionError(detail);
    }
    private static Outcome trial(ClassFixture f,Host app,ObservationTest.Provider service,Map<String,Client> devices,
                                 Original source,Phase phase,PrintWriter details) {
        boolean late=phase!=Phase.BASE;
        String sid=(phase==Phase.REVIEW?"R":late?"D":"")+source.sid(),url="/sessions/"+sid;
        Client teacher=devices.get(GV);
        var roster=new ArrayList<>(source.rows());
        Collections.shuffle(roster,new Random(3321L+source.n()));
        String proxy=roster.stream().filter(x->!x.present()).findFirst().orElseThrow().id();
        var delayed=new LinkedHashMap<String,Map<String,String>>();
        var first=new HashMap<String,String>();
        var instant=new HashMap<String,Long>();
        int start=service.calls.get(),acks=0,repeats=0;
        int beforeUdp=app.stats().rx();
        f.associations.clear();
        f.api.schedule(sid,"HK1","S5",GV,f.t.now,600,AREA,roster.stream().map(Old::id).toList());
        teacher.post("/campus/"+sid+"/open");
        String qr=teacher.get(url+"/project").get("qr");
        long clock=BASE+Duration.between(LocalTime.of(8,0),LocalTime.parse(roster.getFirst().time())).toMillis();
        must(clock>f.t.now,"bad source time");
        f.t.now=clock;
        for(var entry:roster) {
            String id=entry.id();
            var c=devices.get(id);
            boolean canSign=entry.present()||source.kind().equals("RELAY_VISITOR");
            boolean inArea=entry.present()||source.kind().equals("LOAN_VISITOR");
            boolean lateInClass=late&&entry.present()&&delayed.size()<3;
            must(entry.delivered()&&entry.time().equals(csvTime(clock)),"not a source receipt");
            var result=c.send(sid,c.post(url+"/admit","qr",qr));
            must(result.status.equals("RECORDED")&&result.at==clock,"receipt mismatch "+sid+" "+id);
            acks++;repeats+=result.sends-1;instant.put(id,result.at);
            var p=c.post(url+"/probe");
            if(!lateInClass)f.associate(id,inArea?AREA:"B204",clock);
            if(!canSign){
                // No private key operation is available to this client in the loan assumption.
                first.put(id,"NO_SIGNATURE");
                continue;
            }
            var signature=f.signUse(id,p);
            String initial=confirm(c,url,signature);
            if(lateInClass)delayed.put(id,signature);
            must(initial.equals(inArea&&!lateInClass?"SUPPORTED":"WAIT_NETWORK"),sid+" first "+id);
            first.put(id,initial);
        }
        check(sid+" one original UDP send and ACK per client",acks==source.n()&&app.stats().rx()-beforeUdp==acks&&repeats==0);
        Set<String> prior=list(teacher.get(url+"/exceptions"));
        var expected=new HashSet<>(delayed.keySet());expected.add(proxy);
        check(sid+" initial unresolved set",expected.equals(prior)&&prior.size()==(late?4:1));
        if(phase==Phase.REVIEW){
            teacher.post(url+"/close");
            var state=teacher.get(url+"/exceptions");
            must(state.get("state").equals("REVIEW")&&list(state).equals(prior),"unexpected close state");
            var retry=teacher.post(url+"/retry","version",state.get("version"));
            must(Long.parseLong(retry.get("until"))==f.t.now+60_000,"retry length");
        }
        if(late){
            // Same 100 ms delay as LATE. Some original sessions start only 300 ms apart.
            f.t.now+=100;
            for(var e:delayed.entrySet()){
                String id=e.getKey();
                var phone=devices.get(id);
                f.associate(id,AREA,f.t.now);
                var signature=e.getValue();
                if(phase==Phase.REVIEW){
                    var p=phone.post(url+"/probe");
                    must(!p.get("nonce").equals(signature.get("nonce")),"nonce was reused across close");
                    signature=f.signUse(id,p);
                }
                must(confirm(phone,url,signature).equals("SUPPORTED"),"second confirmation failed");
                must(phone.get(url+"/detail").get("at").equals(""+clock),"original receipt changed");
            }
        }
        if(phase!=Phase.REVIEW)teacher.post(url+"/close");
        var remaining=teacher.get(url+"/exceptions");
        Set<String> todo=list(remaining);
        var before=teacher.get(url).get("rows").lines().skip(1).map(s->s.split(",",5)).toList();
        check(sid+" one outstanding case before review decision",todo.equals(Set.of(proxy))&&before.size()==source.n()
                &&before.stream().allMatch(r->r[3].equals(r[1].equals(proxy)?"UNCHECKED":"SUPPORTED")));
        expect(sid+" cannot finalize until teacher review",409,()->teacher.post(url+"/finalize",
                "version",remaining.get("version"),"confirm",sid));
        String subject=todo.iterator().next();
        var decided=teacher.post(url+"/review","student",subject,"decision","ABSENT","seen","no","pin","",
            "version",remaining.get("version"),"reason","Teacher confirmed absence in this synthetic case");
        var done=teacher.post(url+"/finalize","version",decided.get("version"),"confirm",sid);
        var actual=new HashMap<String,String[]>();
        for(String line:teacher.get(url+"/export").get("csv").lines().skip(1).toList()) {
            String[] row=line.split(",",5);
            must(row[0].equals(sid)&&actual.put(row[1],row)==null,"invalid export");
        }
        int wrongTime=0,wrong=0,held=0;
        for(var e:roster) {
            String id=e.id();var row=actual.get(id);
            if(!row[2].equals(e.time())||!row[2].equals(csvTime(instant.get(id))))wrongTime++;
            if(!row[3].equals(e.present()?"SUPPORTED":"ABSENT"))wrong++;
            if(e.present()&&todo.contains(id))held++;
            details.println(String.join(",",source.sid(),sid,id,e.time(),csvTime(instant.get(id)),first.get(id),
                    ""+delayed.containsKey(id),""+todo.contains(id),row[2],row[3]));
        }
        int lookups=service.calls.get()-start;
        check(sid+" exported decisions and all original times",done.get("state").equals("FINAL")
                &&actual.size()==acks&&wrong==0&&wrongTime==0&&held==0);
        check(sid+" HTTPS observation count",lookups==source.n()+(late?3:0)-(source.kind().equals("LOAN_VISITOR")?1:0));
        return new Outcome(acks,lookups,prior.size(),todo.size(),held,wrong,wrongTime,repeats);
    }
    private static void series(Phase phase,List<Original> scenarios,PrintWriter summary,PrintWriter details)throws Exception{
        boolean late=phase!=Phase.BASE;
        try(var f=new ClassFixture(150)) {
            var service=new ObservationTest.Provider(f);
            var key=key();String pass=UUID.randomUUID().toString();
            service.machines.enroll("lookup",false,"LAB",pass,key.getPublic());
            try(var upstream=new Host(f.book,service.machines,f.dir,service);
                var app=new Host(f.book,f.auth,f.dir,f.api,4096,true)) {
                var c=client(upstream);c.login("lookup",pass,key.getPrivate());f.source=new SignedWifiClient(c);
                var clients=new HashMap<String,Client>();
                for(var id:f.phones.keySet())clients.put(id,signedIn(app,f,id));
                int received=0,checked=0,initial=0;
                for(var s:scenarios){
                    var o=trial(f,app,service,clients,s,phase,details);
                    received+=o.ack;checked+=o.todo;initial+=o.before;
                    summary.println(phase+","+s.sid()+","+s.kind()+","+o.ack+","+o.lookups+","+o.before+
                        ","+o.todo+","+o.unresolvedHonest+","+o.wrong+","+o.wrongTime+","+o.repeats);
                }
                check("end-to-end count "+phase,received==794&&checked==8&&initial==(late?32:8)&&
                    service.calls.get()==(late?814:790)&&app.stats().replies()==794&&app.stats().dropped()==0);
            }
        }
    }
    public static void main(String[] args)throws Exception {
        var original=read();
        try(var s=new PrintWriter(Files.newBufferedWriter(Path.of("roundtrip.csv"),StandardCharsets.UTF_8));
            var d=new PrintWriter(Files.newBufferedWriter(Path.of("roundtrip-users.csv"),StandardCharsets.UTF_8))) {
            s.println("series,source,scenario,ack,lookups,initial_pending,teacher_rows,legitimate_held,final_errors,time_changes,repeated_sends");
            d.println("source,session,student,original,ack,first,recovered,teacher_decision,exported,final");
            for(var phase:Phase.values())series(phase,original,s,d);
            if(s.checkError()||d.checkError())throw new java.io.IOException("cannot save results");
        }
        System.out.println("PASS roundtrip "+count);
    }
}
