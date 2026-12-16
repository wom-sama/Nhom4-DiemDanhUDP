package ltm;
import java.util.*;
import static ltm.Check.*;
import static ltm.ClassFixture.*;
import static ltm.Federation.*;

/** Compare operational steps on the two-role profile, independently of the older Campus tests. */
public final class TeachingTest {
    static final String SID="LTM04",S="/sessions/"+SID,H="/campus/"+SID;
    static final String A="SV1",B="SV2",C="SV3",D="SV4",E="SV5";
    static Client login(ClassFixture x,Host host,String id)throws Exception{
        var c=new Client("127.0.0.1",host.http(),host.port(),host.certificate());
        String nonce=c.post("/challenge","user",id).get("nonce");
        c.federate(Federation.assertion(id,nonce,"LOGIN",x.t.now+30_000,x.phones.get(id).login(),x.issuer.getPrivate()));
        return c;
    }
    static Map<String,String> group(Client gv,String version,String direct,String manual,String absent){
        return gv.post(S+"/batch","version",version,"confirm",SID,"direct",direct,"manual",manual,"absent",absent,
            "reason","Individual decisions after checking identities");
    }
    public static void main(String[] args)throws Exception{
        try(var x=new ClassFixture(107);var host=new Host(x.book,x.auth,x.dir,x.api,4096,true)){
            x.add("GV02",true,"S5");
            List<String> ids=new ArrayList<>();for(int i=1;i<=107;i++)ids.add("SV"+i);
            x.api.schedule(SID,"HK1","S5",GV,x.t.now,480,AREA,ids.subList(0,106));
            x.api.schedule("LTM05","HK2","S5",GV,x.t.now+86_400_000,480,AREA,ids);
            x.calendar.person(A,"Hà Ánh","22A");
            var gv=login(x,host,GV);var other=login(x,host,"GV02");
            var a=login(x,host,A);var b=login(x,host,B);
            var last=login(x,host,"SV107");
            check("A02 mock federation bound to the registered key",a.get("/campus/home").get("action").equals("EMPTY"));
            check("A07 teacher terms",gv.get("/campus/terms").get("terms").equals("HK1,HK2"));
            check("A06 course from schedule",gv.post("/campus/schedule","term","HK1").get("slots").contains(SID));
            expect("A06 wrong teacher",403,()->other.post(H+"/open"));
            expect("A06 future session",409,()->gv.post("/campus/LTM05/open"));
            expect("teacher cannot change policy",400,()->gv.post(H+"/open","mode","SAMPLE"));
            gv.post(H+"/open");
            check("B01 106 pre-approved students",gv.get(S+"/summary").get("total").equals("106"));
            check("A05 shortcut only to own open class",a.get("/campus/home").get("slots").equals(SID)&&
                last.get("/campus/home").get("action").equals("EMPTY"));
            x.calendar.refresh(SID,ids);
            var diff=gv.get(H+"/diff");check("B03 preview before adding SV107",diff.get("add").equals("SV107"));
            expect("B03 stale digest",409,()->gv.post(H+"/apply","digest","stale"));
            gv.post(H+"/apply","digest",diff.get("digest"));
            check("B03 verified addition",last.get("/campus/home").get("action").equals("OPEN"));
            check("B04 search by name without accents",gv.post(H+"/search","q","ha anh").get("ids").equals(A));
            check("B04 section search",gv.post(H+"/search","q","22A").get("ids").equals(A));
            expect("B04 no student search",403,()->a.post(H+"/search","q","22A"));
            var disp=gv.get(S+"/project");
            check("B08 projection fields contain no roster or token",disp.keySet().equals(Set.of("qr","code","sid","until")));
            var t=a.post(S+"/admit","qr",Projection.roundtrip(disp));
            check("C01 decoded QR and delivered UDP",a.send(SID,t).status.equals("RECORDED"));
            check("C02 four numeric digits",disp.get("code").matches("[0-9]{4}"));
            var v=b.post(S+"/admit","code",disp.get("code"));var f=packet(v);
            var ack=b.post(S+"/deliver","frame",enc(f));
            check("A01 HTTPS transport with valid ticket",Wire.open(Check.bytes(v,"down"),dec(ack.get("ack")),2).status==Wire.RECORDED);
            // 103 other control rows have a synthetic direct in-memory verification of both signals.
            for(int i=4;i<107;i++){
                String id="SV"+i;x.record(id,SID,disp.get("qr"));x.associate(id,AREA,x.t.now);
                if(!x.confirm(id,SID,x.signUse(id,x.probe(id,SID))).equals("SUPPORTED"))throw new AssertionError("support");
            }
            last.send(SID,last.post(S+"/admit","qr",disp.get("qr")));
            x.associate("SV107",AREA,x.t.now);
            var lastSig=x.signUse("SV107",last.post(S+"/probe"));
            check("107th student receives confirmation across HTTPS",last.raw("POST",S+"/confirm",Form.encode(lastSig)).get("decision").equals("SUPPORTED"));
            var sum=gv.get(S+"/summary");
            check("D03 counts have independent meanings","107".equals(sum.get("total"))&&sum.get("received").equals("106")&&
                sum.get("supported").equals("104")&&sum.get("pending").equals("3"));
            gv.post(S+"/close");
            String ver=gv.get(S+"/exceptions").get("version");
            expect("D01 cannot assign the same row twice",400,()->group(gv,ver,A,C,A));
            expect("D01 cannot mark a row with an existing receipt as MANUAL",409,()->group(gv,ver,A,B,""));
            check("invalid group rolled back completely",a.get(S+"/me").get("decision").equals("UNCHECKED")&&
                gv.get(S+"/exceptions").get("version").equals(ver));
            expect("D01 cannot bulk change auto-supported records",409,()->group(gv,ver,D,"",""));
            var two=group(gv,ver,A,C,"");
            check("D01 one save for two explicit decisions, no default for untouched SV2",
                two.get("changed").equals("2")&&gv.get(S+"/exceptions").get("ids").equals(B));
            expect("outdated list cannot commit",409,()->group(gv,ver,"","",B));
            group(gv,two.get("version"),"","",B);
            b.post(S+"/appeal");
            check("an absent student gets one request for reconsideration before FINAL",
                gv.get(S+"/exceptions").get("ids").equals(B));
            String rev=gv.get(S+"/exceptions").get("version");
            expect("no bulk dismissal of appeals",409,()->group(gv,rev,"","",B));
            var lastVersion=gv.post(S+"/review","student",B,"decision","ABSENT","seen","no","reason","Rechecked individually","version",rev,"pin","").get("version");
            expect("appeal cannot be used to keep reopening the same row",409,()->b.post(S+"/appeal"));
            gv.post(S+"/finalize","version",lastVersion,"confirm",SID);
            var ha=a.post("/campus/history","term","HK1");var hb=b.post("/campus/history","term","HK1");
            check("B05 teacher sees sealed class",gv.post("/campus/history","term","HK1").get("total").equals("1"));
            check("C07 student sees only their own count",ha.get("absent").equals("0")&&hb.get("absent").equals("1")&&
                ha.get("rows").lines().count()==1);
            check("C08 entry, transport, original time, decision",ha.get("rows").contains("|QR|UDP|"+x.t.now+"|DIRECT")&&
                    hb.get("rows").contains("|CODE4|HTTPS|"+x.t.now+"|ABSENT"));
            check("D03 107 rows exported",gv.get(S+"/export").get("csv").lines().count()==108);
        }
        System.out.println("PASS teaching "+count);
    }
}
