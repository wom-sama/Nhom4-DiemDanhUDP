package ltm;

import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Run the two-person example in the slides. The sockets are real, the classroom clock is controlled. */
public final class Demo {
    static Client connected(Host host,Check.Lab lab,String id,int port)throws Exception{
        Client client=new Client("127.0.0.1",host.http(),port,host.certificate());
        client.login(id,lab.passwords.get(id),lab.pairs.get(id).getPrivate());
        return client;
    }
    static void ensure(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    public static void main(String[] args)throws Exception{
        Files.createDirectories(Path.of("evidence"));
        try(var l=new Check.Lab()){
            l.add("gv5",true,"S5");l.add("SV01",false,"S5");l.add("SV02",false,"S5");
            try(Host host=new Host(l.book,l.auth,l.folder);
                Relay a=new Relay(host,Relay.Case.DROP_ACK);
                Relay b=new Relay(host,Relay.Case.DROP_CHECKIN)){
                Client gv=connected(host,l,"gv5",host.port());
                Client one=connected(host,l,"SV01",a.port());
                Client two=connected(host,l,"SV02",b.port());
                String sid=l.sid,s="/sessions/"+sid;
                long start=l.t.now;
                List<String> log=new ArrayList<>();
                gv.post("/sessions","sid",sid,"students","SV01,SV02","seconds","600","mode","SAMPLE");
                log.add("08:00:00   LTM04 / OPEN / S5 / 2 students / classroom clock UTC+07");
                l.t.now=start+596000;
                String code=gv.get(s+"/code").get("code");
                var t1=one.post(s+"/tickets","code",code);
                var t2=two.post(s+"/tickets","code",code);
                log.add("08:09:56   Two short-lived grants, clipped at 08:10:00");
                l.t.now=start+599000;
                var lost=new CountDownLatch(2);
                a.firstEvent=lost::countDown;b.firstEvent=lost::countDown;
                try(var pool=Executors.newFixedThreadPool(2)){
                    var x=pool.submit(()->one.send(sid,t1));
                    var y=pool.submit(()->two.send(sid,t2));
                    ensure(lost.await(850,TimeUnit.MILLISECONDS),"first datagrams missed demonstration window");
                    log.add("08:09:59   SV01 loses ACK after COMMIT. SV02 loses CHECKIN before server.");
                    l.t.now=start+600000;
                    var rx=x.get(12,TimeUnit.SECONDS);var ry=y.get(12,TimeUnit.SECONDS);
                    ensure(rx.at==start+599000&&rx.status.equals("ALREADY_RECORDED")&&rx.sends==2&&a.sameBytes,"SV01");
                    ensure(ry.at==0&&ry.status.equals("CLOSED")&&ry.sends==2&&b.sameBytes,"SV02");
                    log.add("08:10:00   SV01 "+rx.status+" / 08:09:59.000, SV02 "+ry.status+" / no receipt");
                }
                ensure(gv.get(s).get("logged").equals("1"),"wrong DB count");
                l.t.now=start+602000;
                var sample=gv.post(s+"/sample","size","1","headcount","2");
                ensure(sample.get("mode").equals("FULL")&&sample.get("sample").equals("SV01"),"escalation");
                log.add("08:10:02   1 receipt, 2 people counted. REVIEW / FULL");
                String personal=one.post(s+"/proof").get("pin");
                l.t.now=start+614000;
                gv.post(s+"/review","version",gv.get(s).get("version"),"student","SV01","decision","VERIFIED",
                        "seen","yes","reason","Thẻ và mã khớp","pin",personal);
                log.add("08:10:14   SV01 VERIFIED after a simulated in-person check");
                l.t.now=start+615000;
                two.post(s+"/appeal");log.add("08:10:15   SV02 PENDING");
                l.t.now=start+628000;
                gv.post(s+"/review","version",gv.get(s).get("version"),"student","SV02","decision","MANUAL",
                        "seen","yes","reason","Đã kiểm thẻ tại lớp","pin","");
                log.add("08:10:28   SV02 MANUAL after simulated card inspection, no UDP time");
                l.t.now=start+630000;
                gv.post(s+"/finalize","version",gv.get(s).get("version"),"confirm",sid);
                String csv=gv.get(s+"/export").get("csv");
                ensure(csv.contains("SV01,08:09:59.000,VERIFIED")&&csv.contains("SV02,,MANUAL")&&csv.lines().count()==3,
                       "CSV must distinguish network evidence from lecturer decisions");
                log.add("08:10:30   FINAL / 2 confirmed / 1 UDP receipt");
                Files.writeString(Path.of("evidence/LTM04.csv"),csv,StandardCharsets.UTF_8);
                Files.writeString(Path.of("evidence/audit.tsv"),"seq\tepoch_ms\tactor\taction\tstudent\treason\n"
                     +gv.get(s+"/audit").get("audit"),StandardCharsets.UTF_8);
                Files.write(Path.of("evidence/scenario.txt"),log,StandardCharsets.UTF_8);
                log.forEach(System.out::println);System.out.print(csv);
                one.logout();two.logout();gv.logout();
            }
        }
    }
}
