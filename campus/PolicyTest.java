package ltm;

import java.util.*;
import static ltm.Check.*;

/** Boundary tests. No evidence from the test oracle is passed to triage. */
public final class PolicyTest {
    static final String GV="gv5";
    static final String STUDENTS="SV01,SV02,SV03,SV04,SV05,SV06";
    static void decision(Lab x,String id,String what){
        x.post(GV,"/review","student",id,"decision",what,"seen",Set.of("ABSENT","PENDING").contains(what)?"no":"yes",
            "reason","Observed by teacher","pin","");
    }
    static void seal(Lab x){
        x.post(GV,"/finalize","version",x.get(GV,"").get("version"),"confirm",x.sid);
    }
    static void give(Lab x,String id){
        byte[] request=Check.packet(x.ticket(id));
        if(x.book.udp(request)==null)throw new AssertionError("UDP");
    }
    static Map<String,String> triage(Lab x,int count,String trusted) {
        return x.post(GV,"/triage","headcount",""+count,"trusted",trusted,"version",x.get(GV,"").get("version"));
    }
    static void first(Lab x){
        x.create(STUDENTS,"ASSISTED");
        give(x,"SV01");
        x.post(GV,"/close");
        expect("teacher cannot bypass triage with legacy sample",409,()->x.post(GV,"/sample","size","1","headcount","1"));
        expect("student cannot triage",403,()->x.post("SV01","/triage"));
        check("no trusted room evidence => FULL",triage(x,1,"yes").get("mode").equals("FULL"));
        expect("cannot lower FULL",409,()->triage(x,1,"yes"));
        decision(x,"SV01","DIRECT");
        expect("cannot seal unknowns after outage",409,()->seal(x));
        for(String s:STUDENTS.split(",")) if(!s.equals("SV01"))decision(x,s,"ABSENT");
        seal(x);
    }
    static void advanced(Lab x)throws Exception{
        x.sid="B02";
        x.create(STUDENTS,"ASSISTED");
        for(String s:STUDENTS.split(",")){
            if(!s.equals("SV06"))give(x,s);
            if(!s.equals("SV05"))x.book.witness(x.tokens.get(s),x.sid);
        }
        expect("repeated witness cannot refresh evidence",409,()->x.book.witness(x.tokens.get("SV01"),x.sid));
        expect("other teacher cannot witness",403,()->x.book.witness(x.tokens.get("gv6"),x.sid));
        x.post(GV,"/close");
        expect("no evidence after close",409,()->x.book.witness(x.tokens.get("SV05"),x.sid));
        expect("triage with old snapshot",409,()->x.post(GV,"/triage","headcount","5","trusted","yes","version","0"));
        var split=triage(x,5,"yes");
        var ids=Set.of(split.get("sample").split(","));
        check("equal counts still flag both mismatches and three random matches",ids.size()==5&&ids.containsAll(List.of("SV05","SV06")));
        check("matched receipt is marked SUPPORTED only, not verified",x.get(GV,"").get("rows").contains(",SUPPORTED,"));
        expect("forbidden automatic teacher verdict",400,()->decision(x,"SV05","SUPPORTED"));
        expect("FINAL blocked while exceptions pending",409,()->seal(x));
        decision(x,"SV05","ABSENT");decision(x,"SV06","MANUAL");
        for(String id:ids)if(!Set.of("SV05","SV06").contains(id))decision(x,id,"DIRECT");
        check("two explained exceptions do not require everyone",x.get(GV,"").get("mode").equals("ASSISTED"));
        seal(x);
        x.book.close();
        x.book=new Book(x.folder.resolve("journal"),x.secret,x.auth,x.t,150,true);
        check("reopen retains original state and distinctions",x.get(GV,"").get("state").equals("FINAL")
             &&x.get(GV,"").get("rows").contains(",SUPPORTED,")&&x.get("SV06","/me").get("at").equals("0"));
        x.sid="B03";x.create(STUDENTS,"FULL");give(x,"SV01");x.post(GV,"/close");
        expect("FULL cannot switch to ASSISTED",409,()->triage(x,1,"yes"));
        x.sid="B04";x.create(STUDENTS,"ASSISTED");
        for(String id:STUDENTS.split(",")){give(x,id);x.book.witness(x.tokens.get(id),x.sid);}
        x.post(GV,"/close"); check("more matching devices than people => FULL",triage(x,5,"yes").get("mode").equals("FULL"));
        x.sid="B05";x.create(STUDENTS,"ASSISTED");
        for(String id:STUDENTS.split(",")){give(x,id);x.book.witness(x.tokens.get(id),x.sid);}
        x.post(GV,"/close"); var p=triage(x,6,"yes");
        String first=p.get("sample").split(",")[0];
        decision(x,first,"ABSENT");
        var now=x.get(GV,"");
        check("false matched receipt forces FULL and invalidates automation",now.get("mode").equals("FULL")&&!now.get("rows").contains(",SUPPORTED,"));
        expect("cannot finalize stale automatic verdicts",409,()->seal(x));
        x.sid="B06";x.create(STUDENTS,"ASSISTED");
        for(String id:STUDENTS.split(",")){give(x,id);x.book.witness(x.tokens.get(id),x.sid);}
        x.post(GV,"/close");x.post("SV06","/appeal");
        check("appeal excludes automation",Set.of(triage(x,6,"yes").get("sample").split(",")).contains("SV06"));
        x.post(GV,"/recount","headcount","6","reason","Recount at desk");
        check("recount clears SUPPORTED",!x.get(GV,"").get("rows").contains(",SUPPORTED,")&&x.get(GV,"").get("mode").equals("FULL"));
    }
    public static void main(String[] args)throws Exception {
        try(var x=new Lab()){
            x.add(GV,true,"S5"); x.add("gv6",true,"S5");
            for(String s:STUDENTS.split(","))x.add(s,false,"S5");
            expect("default profile rejects ASSISTED",400,()->x.create(STUDENTS,"ASSISTED"));
            x.book.close();
            x.book=new Book(x.folder.resolve("journal"),x.secret,x.auth,x.t,150,true);
            first(x);
            advanced(x);
        }
        System.out.println("PASS policy "+count);
    }
}
