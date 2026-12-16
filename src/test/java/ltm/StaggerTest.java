package ltm;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static ltm.Check.*;
import static ltm.ClassFixture.*;

/** Independent experiment: all 100 have receipts. Only the Java /confirm handler is timed. */
public final class StaggerTest {
    private static final int N=100;
    private static final Set<String> WAIT=Set.of("WAIT_NETWORK","SUPPORTED");
    record Job(String user,Map<String,String> proof,long until,int seed){}
    record Outcome(String user,String first,String last,int calls,long elapsed){}
    private static final class Burst {
        final ClassFixture f;
        final String sid;
        final long base;
        volatile long start;
        final AtomicInteger active=new AtomicInteger(),peak=new AtomicInteger(),count=new AtomicInteger();
        final CountDownLatch ready=new CountDownLatch(N),go=new CountDownLatch(1);
        final boolean outage;
        Burst(ClassFixture fixture,String name,boolean outage){
            this.outage=outage;sid=name;f=fixture;base=f.t.now;
        }
        long elapsed(){return TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);}
        synchronized long tick(){return f.t.now=base+elapsed();}
        Classroom.Stamp read(String cert,String nonce){
            count.incrementAndGet();
            peak.accumulateAndGet(active.incrementAndGet(),Math::max);
            try{
                Thread.sleep(80);
                var s=f.associations.get(cert);
                if(outage||s==null)return null;
                long at=tick();
                return located(nonce,new Seen(s.cert(),s.area(),at),f.network.getPrivate(),f.locator.getPrivate(),
                        location("F3",600,500,100,at));
            }catch(InterruptedException stop){Thread.currentThread().interrupt();return null;}
            finally{active.decrementAndGet();}
        }
        Outcome run(Job j)throws Exception {
            var rng=new Random(j.seed);
            ready.countDown();go.await();
            tick();
            String first=f.confirm(j.user,sid,j.proof);
            String result=first;
            int calls=1;
            while(calls<3&&result.equals("WAIT_NETWORK")){
                int pause=ConfirmationRetry.pauseMillis(calls,j.until-tick(),rng);
                if(pause<0)break;
                Thread.sleep(pause);
                if(tick()>=j.until)break;
                result=f.confirm(j.user,sid,j.proof);calls++;
            }
            if(!WAIT.contains(result))throw new AssertionError("Unexpected outcome");
            return new Outcome(j.user,first,result,calls,elapsed());
        }
    }
    static void trial(int attempt,PrintWriter log,PrintWriter byUser)throws Exception{
        String sid="WIFI"+attempt;
        boolean outage=attempt==4;
        try(var f=new ClassFixture(N)){
            var burst=new Burst(f,sid,outage);
            f.source=burst::read;
            var ids=new ArrayList<String>();
            for(int i=1;i<=N;i++)ids.add("SV"+i);
            var shuffle=new Random(9901L+attempt);
            Collections.shuffle(ids,shuffle);
            String outside=ids.get(0);
            String qr=f.open(sid,ids);
            var jobs=new ArrayList<Job>();
            for(String id:ids){
                f.record(id,sid,qr);
                f.associate(id,id.equals(outside)?"B204":AREA,f.t.now);
                var p=f.probe(id,sid);
                jobs.add(new Job(id,f.signUse(id,p),Long.parseLong(p.get("until")),shuffle.nextInt()));
            }
            var before=ReplayTest.snapshot(f,sid);
            Collections.shuffle(jobs,shuffle);
            var list=new ArrayList<Outcome>();
            try(var executor=Executors.newVirtualThreadPerTaskExecutor()){
                var tasks=new ArrayList<Future<Outcome>>();
                for(var j:jobs)tasks.add(executor.submit(()->burst.run(j)));
                boolean allReady=burst.ready.await(20,TimeUnit.SECONDS);
                burst.start=System.nanoTime();burst.go.countDown();
                if(!allReady)throw new AssertionError("barrier");
                for(var task:tasks)list.add(task.get(20,TimeUnit.SECONDS));
            }
            burst.tick();f.teach(sid,"close",Map.of());
            var after=ReplayTest.snapshot(f,sid);
            var pending=ReplayTest.queue(f,sid);
            int first=0,last=0,requests=0;
            long elapsed=0;
            for(var r:list){
                if(!r.first.equals("SUPPORTED"))first++;
                if(!r.last.equals("SUPPORTED"))last++;
                if(r.last.equals("SUPPORTED")==pending.contains(r.user))throw new AssertionError("decision");
                elapsed=Math.max(elapsed,r.elapsed);requests+=r.calls;
                byUser.printf("%s,%s,%b,%s,%s,%d,%d%n",sid,r.user,!r.user.equals(outside),r.first,r.last,r.calls,r.elapsed);
            }
            log.printf("%s,%b,%s,%d,%d,%d,%d,%d,%d,%d%n",sid,outage,outside,first,last,last-1,requests,
                       burst.count.get(),burst.peak.get(),elapsed);
            System.out.printf("%s pending %d -> %d, valid held %d, provider calls %d, requests %d, peak %d, last %d ms%n",
                             sid,first,last,last-1,burst.count.get(),requests,burst.peak.get(),elapsed);
            check(sid+" outside still pending",pending.contains(outside));
            check(sid+" original times",before.size()==N&&after.size()==N&&ids.stream()
                .allMatch(id->before.get(id)[2].equals(after.get(id)[2])));
            check(sid+" bounded lookup pressure",burst.peak.get()<=8&&requests<=3*N);
            expect(sid+" final cannot skip cases",409,()->f.finish(sid));
            check(sid+" expected direction",outage?first==N&&last==N:first>last&&last>0);
        }
    }
    public static void main(String[] args)throws Exception{
        check("not enough lifetime",ConfirmationRetry.pauseMillis(1,100,new Random(1))<0);
        check("too many attempts",ConfirmationRetry.pauseMillis(3,14000,new Random(1))<0);
        try(var log=new PrintWriter(Files.newBufferedWriter(Path.of("stagger.csv")));
            var rows=new PrintWriter(Files.newBufferedWriter(Path.of("stagger-users.csv")))){
            log.println("session,simulated_outage,outside,initial_pending,final_pending,eligible_waiting,confirm_requests,provider_calls,peak_parallel,elapsed_ms");
            rows.println("session,student,in_zone,initial,after_retry,requests,elapsed_ms");
            for(int i=1;i<=4;i++)trial(i,log,rows);
            if(log.checkError()||rows.checkError())throw new IOException("CSV error");
        }
        System.out.println("PASS stagger "+count);
    }
}
