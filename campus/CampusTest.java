package ltm;
import java.security.*;
import java.util.*;
import static ltm.Check.*;

/** Provisioned identity, no connection to a school directory or a public service. */
public final class CampusTest {
    static void identity()throws Exception{
        try(var x=new Lab()){
            x.add("gv5",true,"S5"); x.add("SV01",false,"S5"); x.add("SV02",false,"S5");
            x.create("SV01,SV02","FULL");
            String old=x.tokens.get("SV01");
            var request=packet(x.ticket("SV01"));
            var idp=key();var next=key();
            var trust=new Federation(x.auth,x.book,idp.getPublic(),x.t);
            String nonce=x.auth.challenge("SV01");
            var move=Federation.assertion("SV01",nonce,"MOVE",x.t.now+30_000,next,idp.getPrivate());
            var forgery=new HashMap<>(move);forgery.put("user","SV02");
            expect("A02 subject cannot be changed",401,()->trust.login(forgery));
            var self=Federation.assertion("SV01",nonce,"MOVE",x.t.now+30_000,next,next.getPrivate());
            expect("A03 no self-service replacement signature",401,()->trust.login(self));
            var wrong=Federation.assertion("SV01",nonce,"LOGIN",x.t.now+30_000,next,idp.getPrivate());
            expect("A02 login assertion cannot change the enrolled key",403,()->trust.login(wrong));
            var bad=new HashMap<>(move);bad.put("role","teacher");
            expect("role is never accepted from the handset",400,()->trust.login(bad));
            String n2=x.auth.challenge("SV01");
            var already=Federation.assertion("SV01",n2,"MOVE",x.t.now+30_000,x.pairs.get("SV02"),idp.getPrivate());
            expect("A03 key bound to another account",409,()->trust.login(already));
            String current=trust.login(move);
            check("A02 registered subject signs challenge",x.auth.require(current).id().equals("SV01")&&!x.auth.require(current).teacher());
            expect("A03 previous session revoked",401,()->x.auth.require(old));
            check("A03 in-flight datagram from lost device rejected",x.book.udp(request)==null);
            expect("A03 no replay",401,()->trust.login(move));
            String n3=x.auth.challenge("SV01");
            var lost=Federation.assertion("SV01",n3,"LOGIN",x.t.now+30_000,x.pairs.get("SV01"),idp.getPrivate());
            expect("A03 old device still rejected",403,()->trust.login(lost));
            var exp=Federation.assertion("SV01",n3,"LOGIN",x.t.now+1,next,idp.getPrivate());
            x.t.now++;
            expect("A02 exclusive assertion deadline",401,()->trust.login(exp));
            var keyOnly=key();
            x.auth.provision("SV03",false,"S5",keyOnly.getPublic());
            var local=x.auth.challenge("SV03");
            var s=signed(keyOnly.getPrivate(),"SV03",local);
            expect("no password fallback for federated-only account",401,()->x.auth.login("SV03","",local,s));
            var a=Federation.assertion("SV03",x.auth.challenge("SV03"),"LOGIN",x.t.now+20_000,keyOnly,idp.getPrivate());
            var token=trust.login(a);
            check("A02 external identity keeps local course",x.auth.require(token).course().equals("S5"));
        }
    }
    static Map<String,String> project(Lab x){return x.get("gv5","/project");}
    static Map<String,String> admit(Lab x,String id,String field,String value){return x.post(id,"/admit",field,value);}
    static void core()throws Exception{
        try(var x=new Lab()){
            x.add("gv5",true,"S5");x.add("gv6",true,"S5");
            for(int i=1;i<=4;i++)x.add("SV0"+i,false,"S5");
            x.book.close();x.book=new Book(x.folder.resolve("journal"),x.secret,x.auth,x.t,150,true);
            x.create("SV01,SV02,SV03","ASSISTED");
            var p=project(x);
            check("B08 projection allowlist",p.keySet().equals(Set.of("sid","qr","code","until"))&&p.get("code").matches("[0-9]{4}"));
            expect("B08 projection denied to student",403,()->x.get("SV01","/project"));
            expect("B08 projection denied to another teacher",403,()->x.get("gv6","/project"));
            String decoded=Projection.roundtrip(p);
            check("C01 ZXing authentic raster decode",p.get("qr").equals(decoded));
            expect("C01 malformed class",403,()->admit(x,"SV02","qr",decoded.replace(x.sid,"OTHER")));
            expect("C01 student missing from class",403,()->admit(x,"SV04","qr",decoded));
            for(int i=0;i<3;i++)expect("C02 wrong manual code",403,()->admit(x,"SV01","code",p.get("code").equals("0000")?"9999":"0000"));
            expect("C02 fourth attempt limited",429,()->admit(x,"SV01","code",p.get("code")));
            var t=admit(x,"SV01","qr",decoded);
            var other=admit(x,"SV02","code",p.get("code"));
            var data=packet(t);
            expect("A01 wrong owner for HTTPS alternative",403,()->x.post("SV02","/deliver","frame",Federation.enc(data)));
            var sent=x.post("SV01","/deliver","frame",Federation.enc(data));
            check("A01 web fallback returns an AEAD-protected ACK",Wire.open(bytes(t,"down"),Federation.dec(sent.get("ack")),2).status==1);
            check("A01 original UDP retry reads same row",recv(x.book,t,data).status==2);
            recv(x.book,other,packet(other));
            x.t.now+=30_000;
            var q=project(x);
            check("C02 change on 30-second boundary",!p.get("code").equals(q.get("code"))&&!p.get("qr").equals(q.get("qr")));
            expect("C01 no old QR",403,()->admit(x,"SV03","qr",decoded));
            var me=x.get("SV01","/detail");
            check("C08 method and channel tracked separately",me.get("via").equals("HTTPS")&&me.get("entry").equals("QR"));
            check("C08 backup code goes through UDP too",x.get("SV02","/detail").get("via").equals("UDP")
                    &&x.get("SV02","/detail").get("entry").equals("CODE4"));
            var board=x.get("gv5","");
            expect("B03 teacher cannot remove a row",400,()->x.post("gv5","/extend","version",board.get("version"),"add","SV04","remove","SV01"));
            x.post("gv5","/extend","version",board.get("version"),"add","SV04");
            expect("B03 stale version",409,()->x.post("gv5","/extend","version",board.get("version"),"add","SV04"));
            x.post("gv5","/close");
            expect("B03 list frozen in REVIEW",409,()->x.post("gv5","/extend","version",x.get("gv5","").get("version"),"add","SV04"));
            expect("C01 no QR past close",409,()->project(x));
            PolicyTest.triage(x,3,"no");
            var v=x.get("gv5","").get("version");
            expect("D01 wrong evidence rolls back whole batch",409,()->batch(x,v,"SV01,SV04","SV03","SV02"));
            check("D01 no partial audit",x.get("gv5","").get("version").equals(v)&&x.get("SV01","/me").get("decision").equals("UNCHECKED"));
            expect("D01 no implicit presence when skipped",409,()->PolicyTest.seal(x));
            expect("D01 duplicate choice",400,()->batch(x,v,"SV01,SV02","SV03","SV01"));
            batch(x,v,"SV01,SV02","SV03","SV04");
            expect("D01 no duplicate batch",409,()->batch(x,v,"SV01,SV02","SV03","SV04"));
            PolicyTest.seal(x);
            var total=x.get("gv5","/summary");
            check("D03 each number has a denominator",total.get("total").equals("4")&&total.get("received").equals("2")
                &&total.get("present").equals("3")&&total.get("absent").equals("1")&&total.get("pending").equals("0"));
            check("C08 direct and manual clocks remain separate",x.get("SV03","/detail").get("at").equals("0")
                &&x.get("SV03","/detail").get("judged").equals(""+x.t.now));
        }
    }
    static void batch(Lab x,String version,String direct,String manual,String absent){
        x.post("gv5","/batch","direct",direct,"manual",manual,"absent",absent,"reason","Checked roster in person",
            "version",version,"confirm",x.sid);
    }
    static void replacementDuringReview()throws Exception{
        try(var x=new Lab()){
            x.add("gv5",true,"S5");x.add("SV01",false,"S5");x.create("SV01","FULL");
            var a=x.ticket("SV01");var serialized=packet(a);var original=recv(x.book,a,serialized);
            x.post("gv5","/close");x.post("gv5","/sample","headcount","1","size","1");
            var pin=x.post("SV01","/proof").get("pin");
            var authority=key();var next=key();
            var identity=new Federation(x.auth,x.book,authority.getPublic(),x.t);
            var move=Federation.assertion("SV01",x.auth.challenge("SV01"),"MOVE",x.t.now+30_000,next,authority.getPrivate());
            var previous=x.tokens.put("SV01",identity.login(move));
            expect("A03 old bearer blocked immediately",401,()->x.auth.require(previous));
            expect("A03 former PIN invalid after key replacement",403,()->x.post("gv5","/review","student","SV01",
                "decision","VERIFIED","seen","yes","reason","Card checked","pin",pin));
            check("A03 retired ticket cannot read even in grace",x.book.udp(serialized)==null);
            check("A03 original timestamp retained",x.get("SV01","/me").get("at").equals(""+original.at));
            var current=x.post("SV01","/proof").get("pin");
            x.post("gv5","/review","student","SV01","decision","VERIFIED","seen","yes","reason","Card checked","pin",current);
            PolicyTest.seal(x);
            check("A03 new session completes review without second record",x.get("gv5","").get("logged").equals("1"));
        }
    }
    public static void main(String[] args)throws Exception{
        identity();replacementDuringReview();
        core();
        System.out.println("PASS api "+count);
    }
}
