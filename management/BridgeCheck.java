package ltm;

import java.nio.file.*;
import java.util.*;
import static ltm.Demo.connected;

/** One scheduled lesson, two real loopback rounds, and an independent set of reviewer credentials. */
public final class BridgeCheck {
    private static final List<String> log=new ArrayList<>();
    private static void ok(boolean value,String label){
        if(!value)throw new AssertionError(label);
        log.add("OK "+(log.size()+1)+" "+label);
    }
    interface Task { void run()throws Exception; }
    private static void expect(String code,String label,Task call)throws Exception{
        try{call.run();}
        catch(Reject e){ok(code.equals(""+e.code),label+" ("+e.code+")");return;}
        catch(ReviewBook.Rule e){ok(code.equals(e.getMessage()),label+" ("+e.getMessage()+")");return;}
        throw new AssertionError("expected rejection for "+label);
    }
    public static void main(String[] args)throws Exception{
        Files.createDirectories(Path.of("management"));
        try(var l=new Check.Lab()){
            l.add("gv5",true,"S5");l.add("gv6",true,"S6");l.add("gv7",true,"S5");l.add("SV01",false,"S5");l.add("SV02",false,"S5");
            var reviewers=new Auth(l.t);
            var author=Load.Identity.make("rv5",false);
            author.enroll(reviewers);
            var challenge=reviewers.challenge("rv5");
            String rv=reviewers.login("rv5",author.pass(),challenge,Check.signed(author.keys().getPrivate(),"rv5",challenge));
            String password=UUID.randomUUID().toString();
            var dir=l.folder.resolve("published");
            try(var host=new Host(l.book,l.auth,l.folder);
                var published=new ReviewBook(dir,password)){
                var join=new FinalTransfer(l.auth,reviewers,l.book,published,
                        Map.of("DD81",new FinalTransfer.Slot("S5","B08"),"DD82",new FinalTransfer.Slot("S5","B08")));
                Client sv=connected(host,l,"SV01",host.port());
                String t=l.tokens.get("gv5");
                expect("403","a student cannot select a round",()->join.capture(l.tokens.get("SV02"),"DD81",0));
                expect("403","a teacher cannot select another course",()->join.capture(l.tokens.get("gv6"),"DD81",0));
                expect("403","unlisted round is rejected by timetable",()->join.capture(t,"DD91",0));
                for(int run=1;run<=2;run++){
                    l.sid="DD8"+run;
                    l.create("SV01,SV02","FULL");
                    expect("409","OPEN cannot be published",()->join.capture(t,l.sid,0));
                    String base="/sessions/"+l.sid;
                    String qr="LTM2|"+l.sid+"|"+l.get("gv5","/code").get("code");
                    String code=ReviewBook.parseQR(qr,l.sid);
                    var grant=sv.post(base+"/tickets","code",code);
                    var result=sv.send(l.sid,grant);
                    ok(result.status.equals("RECORDED")&&result.at==l.t.now,"QR string to HTTPS ticket to authenticated UDP "+l.sid);
                    l.post("gv5","/close");
                    expect("409","REVIEW cannot be published",()->join.capture(t,l.sid,0));
                    l.post("gv5","/sample","size","1","headcount",run==1?"2":"1");
                    l.post("gv5","/review","student","SV01","decision","VERIFIED","pin",sv.post(base+"/proof").get("pin"),"seen","yes","reason","Thẻ, mã khớp");
                    l.post("gv5","/review","student","SV02","decision",run==1?"MANUAL":"ABSENT","pin","","seen",run==1?"yes":"no","reason","Đã kiểm tra tại lớp");
                    l.post("gv5","/finalize","confirm",l.sid,"version",l.get("gv5","").get("version"));
                    expect("403","same-course instructor cannot take someone else's session",()->join.capture(l.tokens.get("gv7"),l.sid,0));
                    join.capture(t,l.sid,run-1);
                    ok(published.stats("gv5","B08").rounds()==run,"captured "+l.sid);
                    expect("DUPLICATE","cannot load the same source twice",()->join.capture(t,l.sid,1));
                    l.t.now+=300_000;
                }
                ok(published.stats("gv5","B08").version()==1,"the second source is staged");
                long proposal=published.propose(l.auth.require(t).id(),"B08",1,"ROUND","DD82","Chọn đợt cuối");
                expect("401","main service access token cannot approve",()->join.approve(t,proposal));
                expect("401","reviewer token cannot read the raw book",()->join.capture(rv,"DD81",1));
                join.approve(rv,proposal);
                ok(published.stats("gv5","B08").version()==2&&published.stats("gv5","B08").absent()==1,"V2 uses DD82, one student absent");
                long rollback=published.propose(l.auth.require(t).id(),"B08",2,"RESTORE","1","Khôi phục đợt đầu");
                join.approve(rv,rollback);
                var a=published.read("SV01","B08",3,"SV01");
                var b=published.read("SV02","B08",3,"SV02");
                ok(a.source().equals("DD81")&&a.mark().at().equals("08:00:00.000")&&b.mark().decision().equals("MANUAL")&&b.mark().at().isEmpty(),"V3 restores original time and the empty manual time");
                ok(l.get("gv5","/export").get("csv").contains("SV02,,ABSENT,"),"the original DD82 export still reports ABSENT");
                reviewers.logout(rv);
                expect("401","revoked approval access",()->join.approve(rv,rollback));
                l.auth.logout(t);
                expect("401","revoked owner access",()->join.capture(t,"DD81",1));
            }
            try(var check=new ReviewBook(dir,password)){
                ok(check.stats("gv5","B08").equals(new ReviewBook.Stats(3,2,2,0,2,0,0)),"published state still correct after database reopen");
                Files.write(Path.of("management/B08-audit.tsv"),check.events("gv5","B08"));
            }
        }
        log.add("PASS "+log.size()+" bridge");
        Files.write(Path.of("management/bridge.txt"),log);
        System.out.println(log.getLast());
    }
}
