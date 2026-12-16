package ltm;

import java.util.*;
import java.nio.file.*;
import static ltm.Demo.ensure;

/** Local API regression tests. Only fixture accounts and a disposable database. */
public final class ReviewCheck {
    private static final List<String> results=new ArrayList<>();
    private static void check(String label,boolean ok) {
        ensure(ok,label);
        results.add("OK "+(results.size()+1)+" "+label);
    }
    private static void denied(String label,int status,Runnable cmd) {
        try{cmd.run();throw new AssertionError(label);}
        catch(Reject r){check(label+" ("+status+")",r.code==status);}
    }
    private static Client connect(Check.Lab l,Host host,String who)throws Exception{
        var c=new Client("127.0.0.1",host.http(),host.port(),host.certificate());
        c.login(who,l.passwords.get(who),l.pairs.get(who).getPrivate());
        return c;
    }
    private static Map<String,String> decide(Client gv,String route,String student,String ver){
        return gv.post(route+"/review","student",student,"decision","MANUAL","pin","","version",ver,
                 "seen","yes","reason","Đã kiểm tra trực tiếp");
    }
    public static void main(String[] args)throws Exception{
        Files.createDirectories(Path.of("review"));
        try(var l=new Check.Lab()){
            l.add("gv5",true,"S5");l.add("gv6",true,"S5");l.add("SV01",false,"S5");l.add("SV02",false,"S5");
            l.create("SV01,SV02","SAMPLE");
            try(var host=new Host(l.book,l.auth,l.folder)){
                String route="/sessions/LTM04";
                var gv=connect(l,host,"gv5");var other=connect(l,host,"gv6");var sv=connect(l,host,"SV02");
                gv.post(route+"/close");
                gv.post(route+"/sample","size","0","headcount","0");
                String ver=gv.get(route).get("version");
                var reply=decide(gv,route,"SV01",ver);
                var board=gv.get(route);
                check("server returns committed version",board.get("version").equals(reply.get("version"))&&!ver.equals(reply.get("version")));
                check("response reports escalation to FULL","FULL".equals(reply.get("mode"))&&reply.get("mode").equals(board.get("mode")));
                denied("do not overwrite from a stale view",409,()->decide(gv,route,"SV01",ver));
                sv.post(route+"/appeal");
                String nextVer=reply.get("version");
                denied("an intervening appeal invalidates the client cache",409,()->decide(gv,route,"SV02",nextVer));
                var changed=gv.get(route);
                check("appeal persists until reconciled",changed.get("rows").contains(",SV02,,PENDING,"));
                var confirmation=decide(gv,route,"SV02",changed.get("version"));
                check("refresh and recheck allow second record",confirmation.get("version").equals(gv.get(route).get("version")));
                String p=route+"/audit-page";
                denied("student may not read audit pages",403,()->sv.post(p,"before","0"));
                denied("teacher in the same class but not the owner",403,()->other.post(p,"before","0"));
                denied("missing cursor",400,()->gv.post(p));
                denied("negative cursor",400,()->gv.post(p,"before","-1"));
                denied("overflow cursor",400,()->gv.post(p,"before","9999999999999999999999"));
                denied("malformed cursor",400,()->gv.post(p,"before","12E3"));
                denied("extra field",400,()->gv.post(p,"before","0","limit","200"));
                denied("wrong method",405,()->gv.get(p));
                var first=gv.post(p,"before","0");
                check("short page terminates","0".equals(first.get("next"))&&first.get("audit").equals(gv.get(route+"/audit").get("audit")));
                int added=100-(int)first.get("audit").lines().count();
                for(int i=0;i<added;i++)confirmation=decide(gv,route,"SV01",confirmation.get("version"));
                var exact=gv.post(p,"before","0");
                check("exactly 100 events has no continuation",exact.get("next").equals("0")&&exact.get("audit").lines().count()==100);
                confirmation=decide(gv,route,"SV01",confirmation.get("version"));
                var front=gv.post(p,"before","0");
                String newest=front.get("audit");
                check("101 events require a continuation",!front.get("next").equals("0")&&newest.lines().count()==100);
                check("legacy view equals the first page",newest.equals(gv.get(route+"/audit").get("audit")));
                gv.post("/sessions","sid","OTHER","students","SV01","mode","FULL","seconds","300");
                confirmation=decide(gv,route,"SV01",confirmation.get("version"));
                var last=gv.post(p,"before",front.get("next"));
                check("exclusive cursor stable across inserts",last.get("audit").lines().count()==1 && last.get("audit").contains("\tOPEN\t")&&last.get("next").equals("0"));
                check("cursor replay is read only",last.equals(gv.post(p,"before",front.get("next"))));
                check("end of list is empty",gv.post(p,"before","1").get("audit").isEmpty());
                var head=gv.post(p,"before","0");
                var tail=gv.post(p,"before",head.get("next"));
                var join=head.get("audit")+tail.get("audit");
                var seq=join.lines().map(s->Long.valueOf(s.split("\t")[0])).toList();
                check("no events from a different session",seq.size()==102&&join.lines().filter(x->x.contains("\tOPEN\t")).count()==1);
                check("strict descending order, no duplicates",new HashSet<>(seq).size()==102&&seq.equals(seq.stream().sorted(Comparator.reverseOrder()).toList()));
                check("reads do not advance version",confirmation.get("version").equals(gv.get(route).get("version")));
            }
        }
        results.add("PASS "+results.size()+" review");
        Files.write(Path.of("review/checks.txt"),results);
        System.out.println(results.getLast());
    }
}
