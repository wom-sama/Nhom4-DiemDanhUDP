package ltm;

import java.io.PrintWriter;
import java.security.*;
import java.util.*;
import static ltm.Check.*;
import static ltm.Federation.*;

/** Hardware assumption is explicit. The simulated card key is independent of the handset.
 * The reader has a trusted registry. It cannot observe the human holding either object. */
public final class TapTest {
    enum Mode { OK, FORGOT_CARD, PHONE_ONLY, LIVE_RELAY, PHONE_VISITOR, RELAY_VISITOR,
                BOTH_LOANED_VISITOR, READER_DOWN }
    static final int N=107;
    final Map<String,KeyPair> cards=new HashMap<>();
    final KeyPair desk=key();
    final CardDesk station=new CardDesk(desk.getPrivate());
    final CohortTest lab;
    final PrintWriter report;
    TapTest(CohortTest lab,PrintWriter report)throws Exception{
        this.lab=lab;this.report=report;
        for(int i=1;i<=N+1;i++){
            String id="SV"+i;var card=key();cards.put(id,card);
            station.register(id,card.getPublic());
        }
    }
    void scenario(Mode m)throws Exception{
        String sid="TAP"+m.ordinal();
        lab.sid=sid;lab.base="/sessions/"+sid;lab.extra="/campus/"+sid;
        boolean visitor=Set.of(Mode.PHONE_VISITOR,Mode.RELAY_VISITOR,Mode.BOTH_LOANED_VISITOR).contains(m);
        boolean absent=visitor||m==Mode.PHONE_ONLY||m==Mode.LIVE_RELAY;
        boolean dual=m==Mode.BOTH_LOANED_VISITOR;
        boolean lost=m==Mode.READER_DOWN;
        int actual=absent?106:107,head=actual+(visitor?1:0);
        var people=new ArrayList<String>();
        for(int i=1;i<=N;i++)people.add("SV"+i);
        lab.api.slot(sid,"HK1","S5",lab.teacher,lab.t.now,600,lab.room.name,lab.room.publicKey(),people);
        lab.api.requireCard(sid,desk.getPublic());
        lab.post(lab.teacher,lab.extra+"/open",Map.of("mode","ASSISTED"));
        var qr=lab.get("/project").get("qr");
        var facts=new ArrayList<CohortTest.Fact>();
        for(String id:people){
            boolean last=id.equals("SV107");
            var fact=new CohortTest.Fact(id,!last||!absent,true,false,false);
            facts.add(fact);lab.attend(fact,false,qr,false);
            if(lost)continue;
            var ch=lab.post(id,lab.extra+"/nonce",Map.of());
            var proof=new HashMap<>(lab.room.respond(ch,lab.privateKeys.get(id)));
            if(last&&m==Mode.FORGOT_CARD){
                expect("APP cannot omit a mandated room credential",400,()->lab.post(id,lab.extra+"/presence",proof));continue;
            }
            var card=cards.get(last&&absent&&!dual?"SV108":id);
            var binding=CardDesk.context(sid,lab.room.name,ch.get("nonce"),proof.get("roomSig"));
            byte[] signed=sign(card.getPrivate(),binding);
            String observation=station.tap(card.getPublic(),binding,signed);
            if(last&&m==Mode.OK){
                expect("wrong private card key",403,()->station.tap(cards.get("SV1").getPublic(),binding,signed));
                var mix=new HashMap<>(proof);
                var other=CardDesk.context("OTHER",lab.room.name,ch.get("nonce"),proof.get("roomSig"));
                mix.put("cardSig",station.tap(card.getPublic(),other,sign(card.getPrivate(),other)));
                expect("another session's tap is not evidence",403,()->lab.post(id,lab.extra+"/presence",mix));
            }
            proof.put("cardSig",observation);
            if(last&&absent&&!dual){
                expect("another card cannot support "+m,403,()->lab.post(id,lab.extra+"/presence",proof));
            }else lab.post(id,lab.extra+"/presence",proof);
        }
        lab.gv("close",Map.of());
        var summary=lab.get("/summary");
        var triage=lab.gv("triage",Map.of("version",summary.get("version"),"trusted",lost?"no":"yes","headcount",""+head));
        var ids=new HashSet<>(List.of(triage.get("sample").split(",")));
        int inspected=ids.size();lab.sendBatch(ids,facts,false);
        if(visitor&&ids.contains("SV107")){
            expect("visitor counted in headcount, finalization refused "+m,409,
                    ()->lab.gv("finalize",Map.of("version",lab.get("").get("version"),"confirm",sid)));
            lab.gv("recount",Map.of("version",lab.get("").get("version"),"headcount","106","reason","Visitor removed after review"));
            var remaining=new HashSet<>(people);remaining.removeAll(ids);lab.sendBatch(remaining,facts,false);
            ids.addAll(remaining);
        }
        lab.gv("finalize",Map.of("version",lab.get("").get("version"),"confirm",sid));
        var a=lab.get("/summary");
        String last=lab.book.handle(lab.tokens.get("SV107"),"GET",lab.base+"/me",Map.of()).get("decision");
        int wrong=absent&&!last.equals("ABSENT")?1:0;
        int expected=lost||visitor&&!dual?107:m==Mode.OK||dual?3:4;
        report.printf("%s,%s,%d,%d,%s,%s,%d,%d,%s,%s,%s,%d%n",sid,m,actual,head,summary.get("received"),summary.get("room"),inspected,
                ids.size(),a.get("mode"),a.get("supported"),last,wrong);
        check(m+" inspected="+ids.size()+" false support="+wrong, a.get("pending").equals("0")&&
                (ids.size()==expected||dual&&ids.size()==107)&&(wrong==(dual&&!ids.contains("SV107")?1:0)));
        lab.t.now+=100;
    }
    public static void main(String[] args)throws Exception{
        try(var lab=new CohortTest(true);var out=new PrintWriter("tap.csv","UTF-8")){
            out.println("sid,case,ground_present,headcount,receipts,room_card,first_checks,total_checked,final_mode,supported,last_decision,wrong_positive");
            var sim=new TapTest(lab,out);for(var m:Mode.values())sim.scenario(m);
        }
        System.out.println("PASS tap "+count);
    }
}
