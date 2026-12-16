package ltm;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static ltm.Demo.ensure;

/**
 * Same FULL checklist and network service in both arms. The client either downloads the
 * board before each decision or uses the version of the preceding successful decision.
 * There is no simulated human sleep, and this only measures software run on loopback.
 */
public final class CompareReview {
    static final Path dir=Path.of("review");
    static final List<String> rows=new ArrayList<>(List.of("roster,round,order,client,gets,proofs,reviews,finalize,requests,board_bytes,other_bytes,reply_bytes,elapsed_us,receipts,verified,manual,audit_events"));
    static final List<String> logs=new ArrayList<>(List.of("page,events,continues,first_operation,last_operation"));
    private static int encodedLength(Map<String,String> response){
        // Form.encode produces ASCII keys with percent-encoded UTF-8 values.
        return Form.encode(response).length();
    }
    private static void run(Client gv,List<Client> people,ExecutorService prep,int round,int order,boolean reuse)throws Exception {
        int n=people.size();
        String sid="R"+n+"N"+round+(reuse?"K":"B"),route="/sessions/"+sid;
        StringJoiner students=new StringJoiner(",");
        for(int i=0;i<n;i++)students.add(Load.sv(i));
        gv.post("/sessions","sid",sid,"students",students.toString(),"mode","SAMPLE","seconds","600");
        var ready=new ArrayList<Future<Client.Result>>();
        String code=gv.get(route+"/code").get("code");
        for(var c:people.subList(0,n-1)){
            ready.add(prep.submit(()->c.send(sid,c.post(route+"/tickets","code",code))));
        }
        for(var f:ready)ensure(f.get(30,TimeUnit.SECONDS).at>0,"missing receipt");
        gv.post(route+"/close");
        ensure(gv.post(route+"/sample","size",""+(n/5),"headcount",""+n).get("mode").equals("FULL"),"FULL required");
        var replies=new ArrayList<Map<String,String>>();
        var boards=new ArrayList<Map<String,String>>();
        long start=System.nanoTime();
        String version=null;
        for(int i=0;i<n;i++){
            if(i==0||!reuse){
                var board=gv.get(route);
                boards.add(board);version=board.get("version");
            }
            String pin="";
            boolean offline=i==n-1;
            if(!offline){
                var proof=people.get(i).post(route+"/proof");
                replies.add(proof);pin=proof.get("pin");
            }
            var answer=gv.post(route+"/review","student",Load.sv(i),"decision",offline?"MANUAL":"VERIFIED",
                    "pin",pin,"seen","yes","reason","Đã đối chiếu giả lập","version",version);
            ensure("FULL".equals(answer.get("mode")),"FULL must not be downgraded");
            replies.add(answer);version=answer.get("version");
        }
        var last=gv.get(route);
        boards.add(last);
        ensure(last.get("version").equals(version)&&Integer.parseInt(last.get("logged"))==n-1,"read final view");
        replies.add(gv.post(route+"/finalize","confirm",sid,"version",last.get("version")));
        long us=(System.nanoTime()-start)/1000;
        int b=boards.stream().mapToInt(CompareReview::encodedLength).sum();
        int rest=replies.stream().mapToInt(CompareReview::encodedLength).sum();
        ensure(boards.size()==(reuse?2:n+1)&&replies.size()==2*n,"unexpected request count");

        // Everything below is quality control outside the timed interval.
        var csv=gv.get(route+"/export").get("csv");
        var checks=csv.lines().skip(1).toList();
        ensure(checks.size()==n&&checks.stream().filter(s->s.contains(",VERIFIED,")).count()==n-1,"incomplete class");
        ensure(checks.stream().anyMatch(s->s.startsWith(sid+","+Load.sv(n-1)+",,MANUAL,")),"manual time error");
        boolean example=n==107&&round==1&&reuse;
        String before="0";long seq=Long.MAX_VALUE;
        int events=0,pages=0;StringBuilder combined=new StringBuilder();
        do {
            var log=gv.post(route+"/audit-page","before",before);
            var lines=log.get("audit").lines().toList();
            ensure(!lines.isEmpty()&&lines.size()<=100&&pages<3,"invalid audit page");
            for(String line:lines){
                long id=Long.parseLong(line.split("\t")[0]);
                ensure(id<seq,"out-of-order audit");seq=id;
            }
            pages++;events+=lines.size();before=log.get("next");
            if(example){
                combined.append(log.get("audit"));
                logs.add(pages+","+lines.size()+","+(!"0".equals(before))+","+lines.getFirst().split("\t")[3]+","+lines.getLast().split("\t")[3]);
            }
        }while(!before.equals("0"));
        ensure(events==n+4,"must include OPEN, CLOSE, SAMPLE, decisions and FINAL");
        if(example){
            Files.writeString(dir.resolve("R107N1K-audit.tsv"),combined.toString());
            Files.writeString(dir.resolve("R107N1K.csv"),csv);
        }
        String data=String.join(",",""+n,""+round,""+order,reuse?"reuse":"reload",""+boards.size(),""+(n-1),""+n,"1",
                 ""+(boards.size()+replies.size()),""+b,""+rest,""+(b+rest),""+us,""+(n-1),""+(n-1),"1",""+events);
        rows.add(data);System.out.println(data);
    }
    public static void main(String[] args)throws Exception{
        Files.createDirectories(dir);
        var folder=Files.createTempDirectory("ltm-review-");
        var auth=new Auth(System::currentTimeMillis);
        try(var prep=Executors.newFixedThreadPool(6);
            var book=new Book(folder.resolve("ledger"),UUID.randomUUID().toString(),auth,System::currentTimeMillis,150);
            var host=new Host(book,auth,folder)){
            var instructor=Load.Identity.make("gv5",true);
            instructor.enroll(auth);var teacher=instructor.connect(host);
            var futures=new ArrayList<Future<Client>>();
            for(int i=0;i<107;i++){
                var who=Load.Identity.make(Load.sv(i),false);
                futures.add(prep.submit(()->{who.enroll(auth);return who.connect(host);}));
            }
            var apps=new ArrayList<Client>();
            for(var job:futures)apps.add(job.get(90,TimeUnit.SECONDS));
            for(int n:new int[]{40,100,107})for(int pair=0;pair<=4;pair++){
                boolean reuseFirst=pair==1||pair==4;
                run(teacher,apps.subList(0,n),prep,pair,1,reuseFirst);
                run(teacher,apps.subList(0,n),prep,pair,2,!reuseFirst);
            }
            Files.write(dir.resolve("performance.csv"),rows);
            Files.write(dir.resolve("pages.csv"),logs);
            System.out.println("PASS "+(rows.size()-1)+" FULL review trials");
        }finally{
            try(var files=Files.list(folder)){for(Path f:files.toList())Files.delete(f);}
            Files.delete(folder);
        }
    }
}
