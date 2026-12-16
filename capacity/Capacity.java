package ltm;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static ltm.Demo.ensure;

/** Loopback only. The default 100-seat limit is tested independently of the 150-seat pilot. */
public final class Capacity {
    private static final List<String> gate=new ArrayList<>(List.of("profile,roster,http"));
    private static final List<String> results=new ArrayList<>(List.of("scenario,enrolled,round,requests,one_send,total_sends,retry_sends,db_rows,mode,reviewed,undecided,export_rows,p95_us"));
    private static final List<String> raw=new ArrayList<>(List.of("scenario,enrolled,round,student,duration_us,attempts"));
    private static void create(Client gv,String sid,int n){
        var list=new StringJoiner(",");
        for(int i=0;i<n;i++)list.add(Load.sv(i));
        gv.post("/sessions","sid",sid,"students",list.toString(),"mode","SAMPLE","seconds","600");
    }
    private static void gate(Client instructor,int cap){
        for(int enrolled:new int[]{100,101,107,150,151}){
            int status;
            String id="L"+cap+"R"+enrolled;
            try{create(instructor,id,enrolled);status=201;}
            catch(Reject reject){status=reject.code;}
            int expected=enrolled<=cap?201:400;
            ensure(status==expected,"limit "+cap+" with roster "+enrolled+" expected "+expected+" got "+status);
            if(status==201){
                ensure(instructor.get("/sessions/"+id).get("total").equals(""+enrolled),"missing roster row");
                instructor.post("/sessions/"+id+"/close");
            }
            gate.add(cap+","+enrolled+","+status);
            System.out.printf("cap %d roster %d -> %d%n",cap,enrolled,status);
        }
    }
    private record Sample(long time,long at,int sends){}
    private static void measure(List<Load.Identity> people,Host host,Client teacher,
                                ExecutorService pool,ExecutorService prep)throws Exception{
        var jobs=new ArrayList<Future<Client>>();
        for(int i=0;i<150;i++){
            var id=people.get(i);
            jobs.add(prep.submit(()->id.connect(host)));
        }
        var apps=new ArrayList<Client>();
        for(var f:jobs)apps.add(f.get(90,TimeUnit.SECONDS));
        for(int n:new int[]{101,107,150})for(int j=0;j<=3;j++)
            batch(teacher,apps.subList(0,n),j,false,pool,prep);
        batch(teacher,apps.subList(0,107),1,true,pool,prep);
    }
    private static void batch(Client gv,List<Client> people,int round,boolean oneOffline,
                              ExecutorService pool,ExecutorService prep)throws Exception{
        int n=people.size(),expected=oneOffline?n-1:n;
        String sid=(oneOffline?"F":"C")+n+"R"+round,base="/sessions/"+sid;
        create(gv,sid,n);
        var jobs=new ArrayList<Future<Map<String,String>>>();
        String code=gv.get(base+"/code").get("code");
        for(int i=0;i<expected;i++){
            Client c=people.get(i);
            jobs.add(prep.submit(()->c.post(base+"/tickets","code",code)));
        }
        var tickets=new ArrayList<Map<String,String>>();
        for(var j:jobs)tickets.add(j.get(12,TimeUnit.SECONDS));
        var start=new CyclicBarrier(expected);
        var sends=new ArrayList<Future<Sample>>();
        for(int i=0;i<expected;i++){
            int idx=i;
            sends.add(pool.submit(()->{
                start.await(8,TimeUnit.SECONDS);
                long before=System.nanoTime();
                var r=people.get(idx).send(sid,tickets.get(idx));
                long us=(System.nanoTime()-before)/1000;
                ensure(Set.of("RECORDED","ALREADY_RECORDED","FOUND_HTTPS").contains(r.status)&&r.at>0,"missing receipt "+r.status);
                return new Sample(us,r.at,r.sends);
            }));
        }
        var times=new ArrayList<Long>();int attempts=0,single=0;
        for(int i=0;i<sends.size();i++){
            var s=sends.get(i).get(30,TimeUnit.SECONDS);
            times.add(s.time);attempts+=s.sends;if(s.sends==1)single++;
            raw.add((oneOffline?"offline":"all")+","+n+","+round+","+Load.sv(i)+","+s.time+","+s.sends);
        }
        int db=Integer.parseInt(gv.get(base).get("logged"));
        ensure(db==expected,"storage mismatch");
        gv.post(base+"/close");
        var mode=gv.post(base+"/sample","size",""+(n/5),"headcount",""+n);
        ensure(mode.get("mode").equals(oneOffline?"FULL":"SAMPLE"),"wrong selection");
        var chosen=Set.of(mode.get("sample").split(","));
        ensure(chosen.size()==n/5,"wrong sample size");
        int reviewed=0;
        for(int i=0;i<n;i++){
            if(!oneOffline&&!chosen.contains(Load.sv(i)))continue;
            boolean omitted=i>=expected;
            var pin=omitted?"":people.get(i).post(base+"/proof").get("pin");
            var board=gv.get(base);
            if(oneOffline&&i==n-1){
                try{gv.post(base+"/finalize","version",board.get("version"),"confirm",sid);throw new AssertionError("premature close");}
                catch(Reject error){ensure(error.code==409,"wrong status for missing decision");}
            }
            gv.post(base+"/review","student",Load.sv(i),"seen","yes","decision",omitted?"MANUAL":"VERIFIED",
                    "reason","Đã đối chiếu giả lập","version",board.get("version"),"pin",pin);
            reviewed++;
        }
        var finalBoard=gv.get(base);
        ensure(Integer.parseInt(finalBoard.get("logged"))==db,"stored rows changed during review");
        gv.post(base+"/finalize","version",finalBoard.get("version"),"confirm",sid);
        String csv=gv.get(base+"/export").get("csv");
        var lines=csv.lines().skip(1).toList();
        long undecided=lines.stream().filter(x->x.contains(",UNCHECKED,")).count();
        ensure(lines.size()==n&&lines.stream().map(s->s.split(",")[1]).distinct().count()==n,"bad export");
        ensure(undecided==n-reviewed,"undecided mismatch");
        ensure(lines.stream().filter(s->s.contains(",VERIFIED,")).count()==(oneOffline?n-1:n/5),"bad check count");
        if(oneOffline){
            ensure(lines.stream().anyMatch(s->s.startsWith(sid+",SV107,,MANUAL,")),"synthetic time during exception");
            String audit=gv.get(base+"/audit").get("audit");
            ensure(audit.lines().count()==100&&!audit.contains("\tOPEN\t"),"audit limit");
            Files.writeString(Path.of("capacity/F107R1.csv"),csv);
            Files.writeString(Path.of("capacity/F107R1-audit.tsv"),audit);
        }
        String row=String.join(",",(oneOffline?"offline":"all"),n+"",round+"",expected+"",single+"",attempts+"",
            ""+(attempts-expected),db+"",mode.get("mode"),reviewed+"",undecided+"",n+"",Load.quantile(times,0.95)+"");
        System.out.println(row);results.add(row);
    }
    public static void main(String[] args)throws Exception{
        var folder=Files.createTempDirectory("ltm-capacity-study-");
        Files.createDirectories(Path.of("capacity"));
        var auth=new Auth(System::currentTimeMillis);
        var instructor=Load.Identity.make("gv5",true);instructor.enroll(auth);
        try(var prep=Executors.newFixedThreadPool(6);var group=Executors.newFixedThreadPool(150)){
            var people=new ArrayList<Load.Identity>();
            var en=new ArrayList<Future<?>>();
            for(int i=0;i<151;i++){
                var user=Load.Identity.make(Load.sv(i),false);
                people.add(user);
                en.add(prep.submit(()->user.enroll(auth)));
            }
            for(var f:en)f.get(75,TimeUnit.SECONDS);
            for(int cap:new int[]{100,150}){
                var file=folder.resolve("study"+cap);
                String pass=UUID.randomUUID().toString();
                try(var book=cap==100?new Book(file,pass,auth,System::currentTimeMillis):new Book(file,pass,auth,System::currentTimeMillis,150);
                    var host=new Host(book,auth,folder)){
                    var teacher=instructor.connect(host);
                    gate(teacher,cap);
                    if(cap==150)measure(people,host,teacher,group,prep);
                }
            }
            Files.write(Path.of("capacity/limits.csv"),gate);
            Files.write(Path.of("capacity/batches.csv"),results);
            Files.write(Path.of("capacity/times.csv"),raw);
            System.out.println("PASS capacity "+(gate.size()-1)+" limits and "+(results.size()-1)+" trial batches.");
        }finally{
            try(var files=Files.list(folder)){for(Path f:files.toList())Files.delete(f);}
            Files.delete(folder);
        }
    }
}
