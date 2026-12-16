package ltm;

import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static ltm.ClassFixture.*;
import static ltm.Check.*;
import static ltm.RoundTripTest.*;
import static ltm.ReplayTest.csvTime;

/**
 * The same 100 synthetic phones send signed check-ins to the real loopback server.
 * Only the scorer knows which phone is in the corridor. No identity, room coordinate
 * or verdict in this class is built into Classroom, WifiZone, SignedWifiClient or Book.
 */
public final class ZoneSocketTest {
    private enum Case { CLEAR, OUTSIDE, BORDER, RECOVER, OUTAGE, BOTH_WRONG }
    private static final int SIZE=100;

    public static void main(String[] args)throws Exception {
        try(var f=new ClassFixture(SIZE);
            var log=new PrintWriter("zone-sockets.csv",StandardCharsets.UTF_8)){
            var upstream=new ObservationTest.Provider(f);
            var key=key();
            String pass=UUID.randomUUID().toString();
            upstream.machines.enroll("lookup",false,"LAB",pass,key.getPublic());
            try(var controller=new Host(f.book,upstream.machines,f.dir,upstream);
                var app=new Host(f.book,f.auth,f.dir,f.api,4096,true)) {
                var wifi=client(controller);
                wifi.login("lookup",pass,key.getPrivate());
                f.source=new SignedWifiClient(wifi);
                var every=new TreeMap<String,Client>();
                for(String id:f.phones.keySet())every.put(id,signedIn(app,f,id));
                Client teacher=every.remove(GV);
                List<String> ids=new ArrayList<>(every.keySet());
                log.println("case,n,acks,wifi_reads,first_supported,first_check,first_wait,final_supported,review_rows,changed_times,wrong_accept,closed");
                for(Case mode:Case.values())run(f,teacher,every,ids,upstream,app,mode,log);
                check("all network results written",!log.checkError());
            }
        }
        System.out.println("PASS zone-sockets "+count);
    }

    private static void run(ClassFixture f,Client gv,Map<String,Client> clients,List<String> ids,
            ObservationTest.Provider upstream,Host app,Case mode,PrintWriter log)throws Exception {
        Collections.shuffle(ids,new Random(10231L+mode.ordinal()));
        String id=ids.getFirst(); // Rotate which certificate has the changed observation.
        String sid="NET"+mode.ordinal(),url="/sessions/"+sid;
        f.t.now+=1000;
        f.api.schedule(sid,"HK1","S5",GV,f.t.now,600,AREA,ids);
        gv.post("/campus/"+sid+"/open");
        String qr=gv.get(url+"/project").get("qr");
        f.t.now+=2000;
        long at=f.t.now;
        long tx=app.stats().replies();
        int calls=upstream.calls.get(),acks=0,ok=0,requests=0;
        for(String who:ids){
            var c=clients.get(who);
            var result=c.send(sid,c.post(url+"/admit","qr",qr));
            if(!result.status.equals("RECORDED")||result.at!=at)throw new AssertionError(mode+" receipt "+result.status+", sends="+result.sends+", hourMatches="+(result.at==at));
            acks++;requests+=result.sends;
            f.associate(who,AREA,at);
            String ref=f.phones.get(who).cert();
            if(mode==Case.OUTAGE || mode==Case.RECOVER)f.fixes.remove(ref);
            else if(id.equals(who)&&mode==Case.OUTSIDE)f.fixes.put(ref,location("F3",1450,500,100,at));
            else if(id.equals(who)&&mode==Case.BORDER)f.fixes.put(ref,location("F3",1150,500,100,at));
            var signed=f.signUse(who,c.post(url+"/probe"));
            var response=c.confirmUse(sid,at,signed);
            String answer=response.get("decision");
            if(who.equals(id)){
                // Discard the POST response and follow exactly the read-only path after a lost response.
                var actual=c.reconcileUse(sid,at);
                String expected=switch(mode){case OUTSIDE->"PENDING";case BORDER,RECOVER,OUTAGE->"UNCHECKED";default->"SUPPORTED";};
                check("lost confirmation is resolved by reading the original row",actual.get("decision").equals(expected));
                check("mismatched receipt never accepted",c.reconcileUse(sid,at+1).get("decision").equals("UNCERTAIN"));
            }
            if(mode==Case.BORDER&&id.equals(who))
                check("client receives a measurement hint without raw position",response.equals(
                        Map.of("decision","WAIT_NETWORK","action","REMEASURE")));
            if((mode==Case.OUTAGE||mode==Case.RECOVER)&&!"WAIT_SOURCE".equals(response.get("action")))
                throw new AssertionError("outage is not an individual flag");
            if(answer.equals("SUPPORTED"))ok++;
        }
        long replies=app.stats().replies()-tx;
        check(mode+" one UDP response per student in controlled run. Sent="+requests+" replies="+replies,
                acks==SIZE&&replies==acks&&requests==SIZE);
        gv.post(url+"/close");
        var s=gv.get(url+"/exceptions");
        int check=mode==Case.OUTSIDE?1:0;
        int wait=switch(mode){case BORDER->1;case RECOVER,OUTAGE->SIZE;default->0;};
        check(mode+" only flagged people are named for individual review",
                (check==1?id:"").equals(s.get("reviewIds")) && (""+wait).equals(s.get("waitingCount")));
        check(mode+" no early conclusion",ok==SIZE-check-wait&&list(s).size()==check+wait);
        if(check+wait>0)expect(mode+" final blocked",409,()->gv.post(url+"/finalize",
                "version",s.get("version"),"confirm",sid));
        expect(mode+" student cannot see exceptions",403,()->clients.get(id).get(url+"/exceptions"));
        if(mode==Case.BORDER||mode==Case.RECOVER){
            gv.post(url+"/retry","version",s.get("version"));
            f.t.now+=500;
            for(String w:list(s)){
                f.associate(w,AREA,f.t.now);
                Client c=clients.get(w);
                if(!confirm(c,url,f.signUse(w,c.post(url+"/probe"))).equals("SUPPORTED"))
                    throw new AssertionError("retry failed");
            }
        }
        var before=gv.get(url+"/exceptions");
        if(mode==Case.OUTSIDE){
            check("one conflicting row only",list(before).equals(Set.of(id)));
            var act=gv.post(url+"/review","student",id,"decision","ABSENT","seen","no","pin","",
                    "version",before.get("version"),"reason","Checked individually in this simulation");
            check("review changed version",!act.get("version").equals(before.get("version")));
        }
        if(mode!=Case.OUTAGE){
            gv.post(url+"/finalize","version",gv.get(url+"/exceptions").get("version"),"confirm",sid);
        }
        var summary=gv.get(url);
        int changed=0,supported=0,wrong=0;
        boolean closed=summary.get("state").equals("FINAL");
        var unique=new HashSet<String>();
        for(String srow:summary.get("rows").lines().skip(1).toList()){
            String[] row=srow.split(",",5);
            if(!unique.add(row[1])||!row[0].equals(sid))throw new AssertionError("duplicate or crossed classes");
            if(!row[2].equals(csvTime(at)))changed++;
            if(row[3].equals("SUPPORTED")){
                supported++;
                if((mode==Case.OUTSIDE||mode==Case.BOTH_WRONG)&&id.equals(row[1]))wrong++;
            }
            if(row[3].equals("ABSENT")&&(!id.equals(row[1])||mode!=Case.OUTSIDE))
                throw new AssertionError("no automatic absence");
        }
        check(mode+" unique rows, original timestamps",unique.equals(clients.keySet())&&changed==0);
        check(mode+" final state",closed==(mode!=Case.OUTAGE)&&supported==(mode==Case.OUTAGE?0:SIZE-check));
        check(mode+" known failure only if both sources agree on a false location",wrong==(mode==Case.BOTH_WRONG?1:0));
        int reads=upstream.calls.get()-calls;
        check(mode+" exactly one provider lookup per confirmation",reads==SIZE+(mode==Case.OUTAGE?0:wait));
        String row=String.format(Locale.ROOT,"%s,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%b",
                mode,SIZE,acks,reads,ok,check,wait,supported,check,changed,wrong,closed);
        log.println(row);
        System.out.println(row);
    }
}
