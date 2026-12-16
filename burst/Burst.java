package ltm;

import java.nio.file.*;
import java.sql.Connection;
import java.util.*;
import java.util.concurrent.*;
import static ltm.Demo.ensure;

/** Local-only network lab. Exactly 107 students. Shared relays never forward replies to clients.
 * The delay in Client.send is real. Accounts, keys and the H2 database are disposable. */
public final class Burst {
    private static final int N=107;
    private static final Path dir=Path.of("burst");
    private static final List<String> samples=new ArrayList<>(List.of(
            "sid,student,path,elapsed_us,attempts,status,me_epoch_ms,db_epoch_ms"));
    private static final List<String> summary=new ArrayList<>(List.of(
            "sid,pass,clients,attempts,ack_hidden,blocked,found,needs_review,uncertain,db_rows,join_queries,join_rows,join_ms,p50_us,p95_us,max_us,db_open_bytes,mode"));
    private record Timing(long us,Client.Result result){}
    private static Client connect(Load.Identity user,Host server,int port)throws Exception{
        var c=new Client("127.0.0.1",server.http(),port,server.certificate());
        c.login(user.id(),user.pass(),user.keys().getPrivate());
        return c;
    }
    private static Map<String,Long> receipts(Connection monitor,String sid)throws Exception{
        var m=new HashMap<String,Long>();
        try(var q=monitor.prepareStatement("SELECT student, recorded FROM receipts WHERE sid=?")){
            q.setString(1,sid);
            try(var rows=q.executeQuery()){
                while(rows.next())ensure(m.put(rows.getString(1),rows.getLong(2))==null,"duplicate DB receipt");
            }
        }
        return m;
    }
    private static void run(String sid,int pass,int delivered,Client gv,List<Client> apps,
                            Connection monitor,ExecutorService pre,ExecutorService wave,Path folder)throws Exception{
        String base="/sessions/"+sid;
        var roster=new StringJoiner(",");
        for(int i=0;i<N;i++)roster.add(Load.sv(i));
        gv.post("/sessions","sid",sid,"students",roster.toString(),"mode","SAMPLE","seconds","90");
        String code=gv.get(base+"/code").get("code");
        var jobs=new ArrayList<Future<Map<String,String>>>();
        for(Client client:apps)jobs.add(pre.submit(()->client.post(base+"/tickets","code",code)));
        var grants=new ArrayList<Map<String,String>>();
        for(var job:jobs)grants.add(job.get(15,TimeUnit.SECONDS));
        var before=RowScope.reads(monitor);
        var start=new CyclicBarrier(N);
        var times=new ArrayList<Future<Timing>>();
        for(int i=0;i<N;i++){
            int idx=i;
            times.add(wave.submit(()->{
                start.await(10,TimeUnit.SECONDS);
                long t=System.nanoTime();
                var status=apps.get(idx).send(sid,grants.get(idx));
                return new Timing((System.nanoTime()-t)/1000,status);
            }));
        }
        var finishing=new ArrayList<Timing>();
        for(var t:times)finishing.add(t.get(36,TimeUnit.SECONDS));
        var read=RowScope.reads(monitor).since(before);
        var db=receipts(monitor,sid);
        var durations=new ArrayList<Long>();
        int sent=0,found=0,pending=0,unknown=0;
        for(int i=0;i<N;i++){
            Timing f=finishing.get(i);
            var r=f.result;
            String id=Load.sv(i);
            long stamp=db.getOrDefault(id,0L);
            ensure(r.sends==3,"unexpected send count");
            ensure(i<delivered?stamp>0:stamp==0,"DB receipt mismatch for "+id);
            String expected=i<delivered?"FOUND_HTTPS":"NEEDS_REVIEW";
            if("UNCERTAIN".equals(r.status)){
                ensure(r.at==0,"unknown state must not supply a receipt");unknown++;
            }else{
                ensure(expected.equals(r.status)&&stamp==r.at,"outcome mismatch for "+id+" "+r.status);
                if(i<delivered)found++;else pending++;
            }
            sent+=r.sends;durations.add(f.us);
            samples.add(sid+","+id+","+(i<delivered?"ACK_BLACKOUT":"NO_UDP")+","+f.us+","+r.sends+","+r.status+","+r.at+","+stamp);
        }
        ensure(db.size()==delivered&&read.count()>=N-unknown,"unexpected DB or fallback count");
        gv.post(base+"/close");
        String mode=gv.post(base+"/sample","headcount",""+N,"size",""+Math.min(delivered,N/5)).get("mode");
        ensure(mode.equals(delivered==N?"SAMPLE":"FULL"),"check mode");
        String record=String.join(",",sid,""+pass,""+N,""+sent,""+delivered,""+(N-delivered),""+found,""+pending,
            ""+unknown,""+db.size(),""+read.count(),""+read.rows(),String.format(Locale.ROOT,"%.6f",read.millis()),
            ""+Load.quantile(durations,.50),""+Load.quantile(durations,.95),""+Collections.max(durations),
            ""+Load.bytes(folder),mode);
        summary.add(record);
        System.out.println(record);
    }
    public static void main(String[] args)throws Exception{
        Files.createDirectories(dir);
        var folder=Files.createTempDirectory("ltm-burst-");
        var secret=UUID.randomUUID().toString();
        var auth=new Auth(System::currentTimeMillis);
        var file=folder.resolve("state");
        try(var book=new Book(file,secret,auth,System::currentTimeMillis,150);
            var server=new Host(book,auth,folder);
            var monitor=RowScope.monitor(file,secret);
            var noAck=new Relay(server,Relay.Case.ACK_BLACKOUT);
            var noUdp=new Relay(server,Relay.Case.NO_UDP);
            var pre=Executors.newFixedThreadPool(6);
            var wave=Executors.newFixedThreadPool(N)){
            var teacher=Load.Identity.make("gv5",true);
            teacher.enroll(auth);
            var gv=teacher.connect(server);
            var identities=new ArrayList<Load.Identity>();
            var prep=new ArrayList<Future<Client>>();
            for(int i=0;i<N;i++){
                var who=Load.Identity.make(Load.sv(i),false);
                identities.add(who);
                prep.add(pre.submit(()->{who.enroll(auth);return connect(who,server,noAck.port());}));
            }
            var apps=new ArrayList<Client>();
            for(var f:prep)apps.add(f.get(120,TimeUnit.SECONDS));
            int previous=N;
            for(int delivered:new int[]{N,54,0}){
                var blocked=new ArrayList<Future<Client>>();
                for(int i=delivered;i<previous;i++){
                    var who=identities.get(i);
                    blocked.add(pre.submit(()->connect(who,server,noUdp.port())));
                }
                for(int i=delivered;i<previous;i++)apps.set(i,blocked.get(i-delivered).get(90,TimeUnit.SECONDS));
                previous=delivered;
                String prefix=delivered==N?"A":delivered==0?"U":"M";
                for(int pass=0;pass<=2;pass++)run("Q107"+prefix+pass,pass,delivered,gv,apps,monitor,pre,wave,folder);
            }
            Files.write(dir.resolve("times.csv"),samples);
            Files.write(dir.resolve("groups.csv"),summary);
            ensure(samples.size()==1+N*9&&summary.size()==10,"incomplete run");
            System.out.println("PASS 9 groups of 107, including the three warm-ups");
        }finally{
            try(var paths=Files.list(folder)){for(Path f:paths.toList())Files.delete(f);}
            Files.delete(folder);
        }
    }
}

