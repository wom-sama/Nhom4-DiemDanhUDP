package ltm;

import java.util.*;
import static ltm.Check.*;
import static ltm.ClassFixture.*;
import static ltm.TeachingTest.login;

/** Test what students may actually learn from /detail and /campus/history. */
public final class TermTest {
    static String path(String id){return "/sessions/"+id;}
    private static long remaining(Client phone,String sid) {
        return Long.parseLong(phone.get(path(sid)+"/detail").getOrDefault("retryRemainingMs","-1"));
    }
    private static String version(Client gv,String sid) {
        return gv.get(path(sid)+"/exceptions").get("version");
    }
    private static void decision(Client gv,String sid,String who,String value){
        gv.post(path(sid)+"/review","student",who,"decision",value,"reason","Individual verification by teacher",
            "seen",value.equals("ABSENT")?"no":"yes","pin","","version",version(gv,sid));
    }
    private static void finish(Client gv,String sid) {
        gv.post(path(sid)+"/finalize","version",version(gv,sid),"confirm",sid);
    }
    private static Map<String,String> history(Client c,String term){return c.post("/campus/history","term",term);}
    private static void confirm(ClassFixture f,Client student,String id,String sid){
        f.associate(id,AREA,f.t.now);
        var proof=f.signUse(id,student.post(path(sid)+"/probe"));
        String result=student.post(path(sid)+"/confirm","signature",proof.get("signature"),"nonce",proof.get("nonce")).get("decision");
        if(!"SUPPORTED".equals(result))throw new AssertionError(result);
    }
    public static void main(String[] args)throws Exception{
        String sid="HX01",s=path(sid);
        try(var x=new ClassFixture(6);var h=new Host(x.book,x.auth,x.dir,x.api,4096,true)) {
            x.add("GV02",true,"S5");
            var gv=login(x,h,GV);var other=login(x,h,"GV02");
            var c=new HashMap<String,Client>();
            for(int i=1;i<=6;i++)c.put("SV"+i,login(x,h,"SV"+i));
            var a=c.get("SV1");var b=c.get("SV2");
            long initial=x.t.now;
            x.api.schedule(sid,"HK1","S5",GV,initial,240,AREA,List.of("SV1","SV2","SV3","SV4","SV5"));
            gv.post("/campus/"+sid+"/open");
            String qr=gv.get(s+"/project").get("qr");
            for(String name:List.of("SV1","SV2","SV4","SV5")){
                var phone=c.get(name);
                var r=phone.send(sid,phone.post(s+"/admit","qr",qr));
                if(r.at!=initial)throw new AssertionError("receipt "+name);
            }
            check("OPEN does not display a supplementary window",remaining(a,sid)==0);
            x.t.now+=2000;
            confirm(x,b,"SV2",sid);
            gv.post(s+"/close");
            check("closed with no permission to retry",remaining(a,sid)==0);
            expect("another class member cannot read a non-member slot",403,()->c.get("SV6").get(s+"/detail"));
            expect("teacher is not a student",403,()->gv.get(s+"/detail"));
            expect("different teacher may not open the retry period",403,()->other.post(s+"/retry","version",version(gv,sid)));
            gv.post(s+"/retry","version",version(gv,sid));
            check("exactly sixty seconds, using server time",remaining(a,sid)==60000);
            check("no clock for confirmed student",remaining(b,sid)==0);
            check("no clock without a receipt",remaining(c.get("SV3"),sid)==0);
            c.get("SV5").post(s+"/appeal");
            check("no clock during appeal",remaining(c.get("SV5"),sid)==0);
            x.t.now+=13000;
            check("screen S38 shows forty-seven seconds",remaining(a,sid)==47000);
            confirm(x,a,"SV1",sid);
            var detail=a.get(s+"/detail");
            check("separate times for receipt and automatic confirmation",detail.get("at").equals(""+initial)
                  &&(""+x.t.now).equals(detail.get("lastConfirmedAt"))&&detail.get("judged").equals("0"));
            check("no more retry after success",remaining(a,sid)==0);
            x.t.now+=47000;
            check("on the exact deadline external clock is zero",remaining(c.get("SV4"),sid)==0);
            expect("server revalidates even if a cached screen allows retry",409,()->c.get("SV4").post(s+"/probe"));
            decision(gv,sid,"SV3","ABSENT");
            decision(gv,sid,"SV4","DIRECT");
            decision(gv,sid,"SV5","DIRECT");
            var d=c.get("SV4").get(s+"/detail");
            check("manual judgment later than receipt, no automatic proof",d.get("at").equals(""+initial)
                &&d.get("judged").equals(""+x.t.now)&&"0".equals(d.get("lastConfirmedAt")));
            finish(gv,sid);
            check("FINAL sealed and supplementary clock remains off",remaining(a,sid)==0&&a.get(s+"/detail").get("state").equals("FINAL"));
            check("original and later confirmations visible in teacher audit",gv.get(s+"/audit").get("audit").lines()
                .filter(t->t.contains("\tCONFIRM\t")).count()==2);
            for(String next:List.of("HX02","HX03","HX04")){
                x.t.now+=60000;
                x.api.schedule(next,next.equals("HX03")?"HK2":"HK1","S5",GV,x.t.now,240,AREA,List.of("SV1","SV3"));
                gv.post("/campus/"+next+"/open");
                if(next.equals("HX04"))continue;
                gv.post(path(next)+"/close");
                decision(gv,next,"SV1",next.equals("HX02")?"ABSENT":"MANUAL");
                decision(gv,next,"SV3","MANUAL");
                finish(gv,next);
            }
            var h1=history(a,"HK1");var h2=history(a,"HK2");
            check("two sealed classes, one absence, open class excluded",h1.get("total").equals("2")&&h1.get("absent").equals("1")
                &&h1.get("rows").contains("HX01|")&&h1.get("rows").contains("HX02|")&&!h1.get("rows").contains("HX04|"));
            check("second term is independent",h2.get("total").equals("1")&&h2.get("absent").equals("0")&&h2.get("rows").startsWith("HX03|"));
            check("two students with different enrollments",history(b,"HK1").get("total").equals("1")&&history(b,"HK2").get("total").equals("0"));
            check("another teacher sees no school-wide history",history(other,"HK1").get("total").equals("0"));
            check("owner sees just the sealed books by term",history(gv,"HK1").get("total").equals("2")&&history(gv,"HK2").get("total").equals("1"));
            check("schedule includes the open class separately from history",gv.post("/campus/schedule","term","HK1").get("slots").lines().count()==3);
            expect("history cannot substitute student id",400,()->b.post("/campus/history","term","HK1","user","SV1"));
        }
        System.out.println("PASS term "+count);
    }
}
