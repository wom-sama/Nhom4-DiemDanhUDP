package ltm;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.security.cert.CertificateFactory;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;
import java.util.zip.GZIPOutputStream;
import javax.net.ssl.*;

/** Closed loopback benchmark. No target parameter. One login, UDP socket and virtual thread per student. */
public final class Scale {
    private static final long BASE=1797210000000L;
    static final int HTTPS_LIMIT=64;
    static final InetAddress LOOP=InetAddress.getLoopbackAddress();
    static final class Clock implements LongSupplier {
        volatile long start;
        public long getAsLong(){return BASE+(start==0?0:elapsed()/1000);}
        long elapsed(){return (System.nanoTime()-start)/1000;}
    }
    final Clock t=new Clock();
    final int n,shards;
    final String path,run,receiver;
    final Semaphore slots=new Semaphore(HTTPS_LIMIT,true);
    final AtomicInteger concurrent=new AtomicInteger(),peak=new AtomicInteger();
    final List<Node> nodes=new ArrayList<>();
    final List<Course> courses=new ArrayList<>();
    final List<Job> jobs=new ArrayList<>();
    final CountDownLatch go=new CountDownLatch(1);
    final CountDownLatch ready;
    final KeyPair directory;
    boolean overlaps(){return path.equals("OVERLAP");}
    boolean roomMode(){return path.equals("ROOM")||overlaps();}
    private Scale(int n,String path,int shards,int run,String receiver)throws Exception{
        if(!(n==100||n==10000)||!Set.of(1,4,8).contains(shards)||shards>n/100||
            !Set.of("READY","PRESS","ROOM","OVERLAP").contains(path)||run<0||run>12||!Set.of("single","queue","group").contains(receiver))
            throw new IllegalArgumentException();
        this.n=n;this.path=path;this.shards=shards;this.receiver=receiver;
        this.run=path+"-"+n+"-"+shards+"-"+receiver+"-"+run;
        directory=Check.key();ready=new CountDownLatch(n);
    }
    final class Node implements AutoCloseable {
        final Path temp=Files.createTempDirectory("class-scale-");
        final Auth auth=new Auth(t);
        final String secret=UUID.randomUUID().toString();
        Book book=new Book(temp.resolve("room"),secret,auth,t,100,roomMode());
        final Campus campus=roomMode()?new Campus(auth,book,directory.getPublic(),t):null;
        final Host host=new Host(book,auth,temp,campus,receiver.equals("single")?0:4096,receiver.equals("group"));
        final Federation fed=new Federation(auth,book,directory.getPublic(),t);
        final HttpClient client;
        final AtomicInteger sent=new AtomicInteger();
        Node()throws Exception{
            var ks=KeyStore.getInstance(KeyStore.getDefaultType());ks.load(null);
            ks.setCertificateEntry("loop",CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(host.certificate())));
            var tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());tm.init(ks);
            var tls=SSLContext.getInstance("TLSv1.3");tls.init(null,tm.getTrustManagers(),null);
            client=HttpClient.newBuilder().sslContext(tls).connectTimeout(Duration.ofSeconds(5))
                    .proxy(HttpClient.Builder.NO_PROXY).version(HttpClient.Version.HTTP_1_1).build();
        }
        String user(String id,boolean teacher,String course,KeyPair pair)throws Exception{
            auth.provision(id,teacher,course,pair.getPublic());
            var assertion=Federation.assertion(id,auth.challenge(id),"LOGIN",BASE+30_000,pair,directory.getPrivate());
            return fed.login(assertion);
        }
        boolean stopped;
        void stop()throws Exception{
            client.close();host.close();book.close();stopped=true;
            book=new Book(temp.resolve("room"),secret,auth,t,100,roomMode());
        }
        public void close()throws Exception{
            if(!stopped){client.close();host.close();}book.close();
            try(var files=Files.list(temp)){for(var file:files.toList())Files.delete(file);}
            Files.delete(temp);
        }
        Map<String,String> exchange(String url,String token,String body)throws Exception{
            slots.acquire();
            peak.accumulateAndGet(concurrent.incrementAndGet(),Math::max);
            try{
                var builder=HttpRequest.newBuilder(URI.create("https://127.0.0.1:"+host.http()+"/v2"+url))
                    .timeout(Duration.ofSeconds(12)).header("Authorization","Bearer "+token);
                if(body!=null)builder.header("Content-Type",Form.MIME).POST(HttpRequest.BodyPublishers.ofString(body));
                sent.incrementAndGet();
                var r=client.send(builder.build(),HttpResponse.BodyHandlers.ofString());
                if(r.statusCode()!=200)throw new Reject(r.statusCode());
                if(r.version()!=HttpClient.Version.HTTP_1_1||!r.sslSession().orElseThrow().getProtocol().equals("TLSv1.3"))
                    throw new AssertionError("unexpected transport");
                return Form.parse(r.body());
            }finally{concurrent.decrementAndGet();slots.release();}
        }
    }
    final class Course {
        final Node node;
        final String sid,subject,teacher,token,url;
        final List<Job> students=new ArrayList<>();
        String code;
        Room room;
        Course(int i)throws Exception{
            node=nodes.get(i%shards);sid="LTM"+i;subject="C"+i;teacher="GV"+i;url="/sessions/"+sid;
            token=node.user(teacher,true,subject,Check.key());
            if(roomMode())room=new Room("A"+i);
            for(int j=0;j<100;j++)students.add(new Job(this,"SV"+(10001+100*i+j)));
        }
        void open(){
            var ids=new StringJoiner(",");for(var j:students)ids.add(j.id);
            if(roomMode()){
                node.campus.slot(sid,"HK1",subject,teacher,BASE,600,room.name,room.publicKey(),students.stream().map(j->j.id).toList());
                node.campus.call(token,"POST","/campus/"+sid+"/open",Map.of("mode","ASSISTED"));
                code=node.campus.call(token,"GET",url+"/project",Map.of()).get("qr");
                return;
            }
            node.book.handle(token,"POST","/sessions",Map.of("sid",sid,"mode","FULL","seconds","600","students",ids.toString()));
            code=node.book.handle(token,"GET",url+"/code",Map.of()).get("code");
        }
    }
    final class Job {
        final String id;
        final Course c;
        String token,answer="NO_RESULT";
        Map<String,String> ticket;
        byte[] data,tid,down,rid;
        long click,granted,first=-1,last=-1,end,stamp,stored,fromReply;
        int sends;
        boolean setupError;
        PrivateKey device;
        long proofSubmitted,roomStart,roomEnd,roomStored;
        long bothEnd(){return Math.max(end,roomEnd);}
        String evidence="NONE";
        Job(Course c,String id){this.c=c;this.id=id;}
        void prepare(Map<String,String> grant){
            ticket=grant;data=Check.packet(grant);
            tid=Check.bytes(grant,"tid");down=Check.bytes(grant,"down");rid=Wire.open(Check.bytes(grant,"up"),data,1).rid;
        }
        void prove()throws Exception{
            roomStart=t.elapsed();
            try{
                String base="/campus/"+c.sid;
                var nonce=c.node.exchange(base+"/nonce",token,"");
                var proof=c.room.respond(nonce,device);
                evidence=c.node.exchange(base+"/presence",token,Form.encode(proof)).get("state");
            }catch(Reject e){evidence="HTTP_"+e.code;}
            catch(IOException e){evidence="IO_"+e.getClass().getSimpleName();}
            finally{roomEnd=t.elapsed();device=null;}
        }
        void act(ExecutorService pool)throws Exception{
            try(var s=new DatagramSocket(new InetSocketAddress(InetAddress.getByName("127.0.0.1"),0))){
                s.connect(InetAddress.getByName("127.0.0.1"),c.node.host.port());
                ready.countDown();
                go.await();
                click=t.elapsed();
                Future<?> pending=null;
                try{
                    if(path.equals("PRESS")){
                        prepare(c.node.exchange(c.url+"/tickets",token,"code="+c.code));granted=t.elapsed();
                    }
                    if(roomMode()){
                        prepare(c.node.exchange(c.url+"/admit",token,Form.encode(Map.of("qr",c.code))));granted=t.elapsed();
                    }
                    if(overlaps()){
                        proofSubmitted=t.elapsed();
                        pending=pool.submit(()->{prove();return null;});
                    }
                    send(s);
                }catch(Reject e){answer="HTTP_"+e.code;}
                catch(IOException e){answer="IO_"+e.getClass().getSimpleName();}
                finally{end=t.elapsed();}
                // Proof and receipt are separate outcomes. If admission failed, allow the room path anyway.
                if(pending!=null)pending.get();
                else if(roomMode()){
                    proofSubmitted=t.elapsed();
                    prove();
                }
            }catch(SocketException e){
                setupError=true;ready.countDown();throw e;
            }
        }
        void send(DatagramSocket s)throws Exception{
            var out=new DatagramPacket(data,data.length);
            for(int timeout:new int[]{1000,2000,4000}){
                long when=t.elapsed();
                if(first<0)first=when;
                s.send(out);sends++;last=t.elapsed();
                long deadline=last+(timeout+ThreadLocalRandom.current().nextInt(101))*1000L;
                while(true){
                    long left=deadline-t.elapsed();
                    if(left<=0)break;
                    s.setSoTimeout((int)((left+999)/1000));
                    var d=new DatagramPacket(new byte[72],72);
                    try{s.receive(d);}catch(SocketTimeoutException e){break;}
                    var a=Wire.open(down,Arrays.copyOf(d.getData(),d.getLength()),2);
                    if(a==null||!Arrays.equals(a.tid,tid)||!Arrays.equals(a.rid,rid))continue;
                    answer=switch(a.status){
                        case Wire.RECORDED->"ACK"; case Wire.ALREADY_RECORDED->"DUP_ACK";
                        case Wire.CLOSED->"CLOSED";case Wire.TICKET_EXPIRED->"EXPIRED";
                        default->throw new AssertionError("status");
                    };
                    stamp=fromReply=a.at;
                    return;
                }
            }
            stamp=Long.parseLong(c.node.exchange(c.url+"/me",token,null).get("at"));
            answer=stamp==0?"NEEDS_REVIEW":"FOUND";
        }
    }
    private void plan()throws Exception{
        for(int i=0;i<shards;i++)nodes.add(new Node());
        for(int i=0;i<n/100;i++){
            var c=new Course(i);courses.add(c);jobs.addAll(c.students);
        }
        var users=Executors.newFixedThreadPool(8);
        try(users){
            var futures=new ArrayList<Future<?>>();
            for(var j:jobs)futures.add(users.submit(()->{var keys=Check.key();j.token=j.c.node.user(j.id,false,j.c.subject,keys);if(roomMode())j.device=keys.getPrivate();return null;}));
            for(var f:futures)f.get();
        }
        for(var c:courses)c.open();
        // Warm the request path once per node with an authenticated read.
        for(int i=0;i<nodes.size();i++){
            Course c=courses.get(i);
            c.node.exchange(c.url+"/me",c.students.getFirst().token,null);c.node.sent.set(0);
        }
        peak.set(0);
        Collections.shuffle(jobs,new Random(41L));
        if(path.equals("READY")){
            for(var j:jobs)j.prepare(j.c.node.book.handle(j.token,"POST",j.c.url+"/tickets",Map.of("code",j.c.code)));
        }
    }
    private void runTrial()throws Exception{
        long a=System.nanoTime();
        try{
            plan();
            System.out.printf(Locale.ROOT,"Prepared %s in %.2f s. Opening sockets.%n",run,(System.nanoTime()-a)/1e9);
            try(var pool=Executors.newVirtualThreadPerTaskExecutor()){
                var work=new ArrayList<Future<?>>();
                for(var j:jobs)work.add(pool.submit(()->{j.act(pool);return null;}));
                boolean armed=ready.await(60,TimeUnit.SECONDS);
                t.start=System.nanoTime();go.countDown();
                if(!armed)throw new IllegalStateException("barrier timeout");
                for(var f:work)f.get(90,TimeUnit.SECONDS);
            }
            for(var node:nodes)node.stop();
            int duplicate=0,wrongClass=0,wrongTime=0,wrongSuccess=0;
            for(var c:courses){
                var b=c.node.book.handle(c.token,"GET",c.url,Map.of());
                var map=new HashMap<String,Long>();
                for(String line:b.get("rows").split("\r\n")){
                    if(line.startsWith("sid,"))continue;
                    String[] x=line.split(",",5);
                    if(!x[0].equals(c.sid))wrongClass++;
                    long at=x[2].isEmpty()?0:BASE+Duration.between(LocalTime.of(8,0),LocalTime.parse(x[2])).toMillis();
                    if(map.put(x[1],at)!=null)duplicate++;
                }
                for(var j:c.students){
                    if(!map.containsKey(j.id))wrongClass++;
                    j.stored=map.getOrDefault(j.id,0L);
                    if(roomMode()){
                        var me=c.node.book.handle(j.token,"GET",c.url+"/detail",Map.of());
                        j.roomStored=Long.parseLong(me.get("room"));
                        if(j.evidence.equals("ROOM")&&j.roomStored<=0)throw new AssertionError("lost room proof");
                    }
                    if(j.stamp>0&&j.stored==0)wrongSuccess++;
                    if(j.stamp>0&&j.stamp!=j.stored)wrongTime++;
                    if(j.stored>0&&(j.sends==0||j.stored<BASE+j.first/1000||j.stored>=Long.parseLong(j.ticket.get("expires"))))
                        wrongTime++;
                }
                if(map.size()!=100)wrongClass++;
            }
            var stat=new TreeMap<String,Integer>();
            try(var csv=new PrintWriter(new GZIPOutputStream(Files.newOutputStream(Path.of(run+".csv.gz"))))){
                csv.println("session,student,start_us,ticket_us,first_send_us,last_send_us,result_us,sends,result,shown_ms,stored_ms");
                for(var j:jobs){
                    csv.println(String.join(",",j.c.sid,j.id,""+j.click,""+j.granted,""+j.first,""+j.last,""+j.end,
                        ""+j.sends,j.answer,""+j.stamp,""+j.stored));
                    stat.merge(j.answer,1,Integer::sum);
                }
                csv.flush();if(csv.checkError())throw new IOException("results file");
            }
            long[] good=jobs.stream().filter(j->j.stamp>0).mapToLong(j->j.end).sorted().toArray();
            long[] firsts=jobs.stream().mapToLong(j->j.first).filter(v->v>=0).sorted().toArray();
            int delivered=(int)jobs.stream().filter(j->j.stored>0).count();
            var row=new LinkedHashMap<String,String>();
            row.put("run",run);row.put("size",""+n);row.put("classes",""+courses.size());
            row.put("https_peak",""+peak.get());row.put("https_total",""+nodes.stream().mapToInt(aNode->aNode.sent.get()).sum());
            row.put("udp_users",""+firsts.length);row.put("udp_tx",""+jobs.stream().mapToInt(j->j.sends).sum());
            row.put("first_start_us",""+q(firsts,.00001));row.put("last_start_us",""+q(firsts,1));
            row.put("ack_first",""+jobs.stream().filter(j->j.fromReply>0&&j.sends==1).count());
            row.put("ack_any",""+jobs.stream().filter(j->j.fromReply>0).count());
            row.put("confirmed",""+good.length);row.put("within7300",""+Arrays.stream(good).filter(v->v<=7300000L).count());
            row.put("rows",""+delivered);row.put("missing",""+(n-delivered));row.put("duplicates",""+duplicate);
            row.put("wrong_class",""+wrongClass);row.put("wrong_time",""+wrongTime);row.put("wrong_success",""+wrongSuccess);
            row.put("p50_us",""+q(good,.50));row.put("p95_us",""+q(good,.95));row.put("p99_us",""+q(good,.99));
            row.put("last_us",""+jobs.stream().mapToLong(j->j.end).max().orElse(0));row.put("outcomes",stat.toString().replace(",","|"));
            if(roomMode()){
                var seen=new TreeMap<String,Integer>();
                try(var csv=new PrintWriter(new GZIPOutputStream(Files.newOutputStream(Path.of(run+".room.csv.gz"))))){
                    csv.println("session,student,ack_us,room_result_us,result,room_stored_ms,proof_submitted_us,room_start_us");
                    for(var j:jobs){
                        csv.println(String.join(",",j.c.sid,j.id,""+j.end,""+j.roomEnd,j.evidence,""+j.roomStored,""+j.proofSubmitted,""+j.roomStart));
                        seen.merge(j.evidence,1,Integer::sum);
                    }
                    csv.flush();if(csv.checkError())throw new IOException("room results file");
                }
                long[] both=jobs.stream().filter(j->j.stamp>0&&j.evidence.equals("ROOM")).mapToLong(Job::bothEnd).sorted().toArray();
                row.put("room_saved",""+jobs.stream().filter(j->j.roomStored>0).count());
                row.put("both_saved",""+jobs.stream().filter(j->j.roomStored>0&&j.stored>0).count());
                row.put("both_confirmed",""+both.length);row.put("both95_us",""+q(both,.95));
                row.put("room_last_us",""+jobs.stream().mapToLong(j->j.roomEnd).max().orElse(0));
                row.put("room_outcomes",seen.toString().replace(",","|"));
            }
            var snap=nodes.stream().map(v->v.host.stats()).toList();
            row.put("udp_read",""+snap.stream().mapToInt(Host.Stats::rx).sum());
            row.put("processed",""+snap.stream().mapToInt(Host.Stats::handled).sum());
            row.put("reply_tx",""+snap.stream().mapToInt(Host.Stats::replies).sum());
            row.put("q_drop",""+snap.stream().mapToInt(Host.Stats::dropped).sum());
            row.put("q_peak",""+snap.stream().mapToInt(Host.Stats::peak).max().orElse(0));
            row.put("q_max_us",""+snap.stream().mapToLong(Host.Stats::maxWaitUs).max().orElse(0L));
            row.put("rcvbuf",""+snap.getFirst().buffer());
            String summary=String.join(",",row.keySet())+"\n"+String.join(",",row.values())+"\n";
            Files.writeString(Path.of(run+".csv"),summary);System.out.print(summary);
            if(duplicate+wrongClass+wrongTime+wrongSuccess!=0)throw new AssertionError("integrity");
        }finally{
            for(Course c:courses)if(c.room!=null)c.room.close();
            for(Node node:nodes)node.close();
        }
    }
    private static long q(long[] sorted,double p){return sorted.length==0?-1:sorted[(int)Math.ceil(sorted.length*p)-1];}
    public static void main(String[] args)throws Exception{
        Locale.setDefault(Locale.ROOT);
        new Scale(Integer.parseInt(args[0]),args[1],Integer.parseInt(args[2]),Integer.parseInt(args[3]),args[4]).runTrial();
    }
}
