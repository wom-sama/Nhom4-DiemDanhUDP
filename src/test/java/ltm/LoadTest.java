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
public final class LoadTest {
    private static final long BASE=1797210000000L;
    static final int HTTPS_LIMIT=64;
    static final InetAddress LOOP=InetAddress.getLoopbackAddress();
    static final class Clock implements LongSupplier {
        volatile long start;
        public long getAsLong(){return BASE+(start==0?0:elapsed()/1000);}
        long elapsed(){return (System.nanoTime()-start)/1000;}
    }
    final Clock t=new Clock();
    enum Network {ONLINE, DELIVER, FAST, WAIT80, PAIR80, PACED80, RETRY80}
    final Network network;
    private boolean isOnline(){return network==Network.ONLINE||network==Network.DELIVER;}
    private String evidenceLabel(){return isOnline()?"SIGNED":"SUPPORTED";}
    final int n,shards;
    final String run;
    final KeyPair wifi,locator;
    final Semaphore slots=new Semaphore(HTTPS_LIMIT,true);
    final AtomicInteger concurrent=new AtomicInteger(),peak=new AtomicInteger();
    final List<Node> nodes=new ArrayList<>();
    final List<Course> courses=new ArrayList<>();
    final List<Job> jobs=new ArrayList<>();
    final CountDownLatch go=new CountDownLatch(1);
    final CountDownLatch ready;
    final KeyPair directory;
    private LoadTest(int n,int shards,int iteration,Network profile)throws Exception{
        if(!(n==100||n==10000)||!Set.of(1,4,8).contains(shards)||shards>n/100||iteration<0||iteration>12)
            throw new IllegalArgumentException();
        this.n=n;this.shards=shards;
        network=profile;
        if(isOnline()&&shards!=1)throw new IllegalArgumentException("One joint code directory per online run");
        this.run=(network==Network.FAST?"CLASS":network.name())+"-"+n+"-"+shards+"-"+iteration;
        directory=Check.key();wifi=Check.key();locator=Check.key();ready=new CountDownLatch(n);
    }
    final class Node implements AutoCloseable {
        final Path temp=Files.createTempDirectory("class-scale-");
        final Auth auth=new Auth(t);
        final String secret=UUID.randomUUID().toString();
        private Book openBook()throws Exception{
            return isOnline()?Book.online(temp.resolve("lab"),secret,auth,t):
                    Book.classroom(temp.resolve("lab"),secret,auth,t);
        }
        Book book=openBook();
        final Campus campus=new Campus(auth,book,directory.getPublic(),t);
        final Map<String,String> online=new ConcurrentHashMap<>();
        final Classroom api=isOnline()?Classroom.online(auth,book,campus,t):
                new Classroom(auth,book,campus,t,wifi.getPublic(),locator.getPublic(),(cert,nonce)->{
            // Synthetic pre-associated clients only. No controller, biometrics, human time or external network.
            String zone=online.get(cert);
            if(zone==null)return null;
            if(network!=Network.FAST) {
                try{Thread.sleep(80);}catch(InterruptedException end){Thread.currentThread().interrupt();return null;}
            }
            var seen=new ClassFixture.Seen(cert,zone,t.getAsLong());
            return ClassFixture.located(nonce,seen,wifi.getPrivate(),locator.getPrivate(),
                ClassFixture.location("F"+zone,600,500,100,seen.at()));
        });
        final Host host=new Host(book,auth,temp,api,4096,true);
        final Federation fed=new Federation(auth,book,directory.getPublic(),t);
        final HttpClient client;
        final AtomicInteger sent=new AtomicInteger();
        Node()throws Exception{
            if(network==Network.PACED80||network==Network.RETRY80)api.pace(25);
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
            book=openBook();
        }
        public void close()throws Exception{
            if(!stopped){client.close();host.close();}book.close();
            try(var files=Files.list(temp)){for(var file:files.toList())Files.delete(file);}
            Files.delete(temp);
        }
        Map<String,String> exchange(String url,String token,String body)throws Exception{
            slots.acquire();
            try{return exchangeWithPermit(url,token,body);}
            finally{slots.release();}
        }
        private Map<String,String> exchangeWithPermit(String url,String token,String body)throws Exception{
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
            }finally{concurrent.decrementAndGet();}
        }
    }
    final class Course {
        final Node node;
        final String sid,subject,teacher,token,url;
        final List<Job> students=new ArrayList<>();
        String code;
        final String area;
        Course(int i)throws Exception{
            node=nodes.get(i%shards);sid="LTM"+i;subject="C"+i;teacher="GV"+i;url="/sessions/"+sid;
            token=node.user(teacher,true,subject,Check.key());
            area="A"+i;
            if(!isOnline()){
                node.api.coverage(area,Set.of(area));
                node.api.survey(area,ClassFixture.floorPlan("F"+area));
            }
            for(int j=0;j<100;j++)students.add(new Job(this,"SV"+(10001+100*i+j)));
        }
        void open(){
            node.api.schedule(sid,"HK1",subject,teacher,BASE,600,area,students.stream().map(j->j.id).toList());
            node.api.call(token,"POST","/campus/"+sid+"/open",Map.of());
            code=node.api.call(token,"GET",url+"/project",Map.of()).get("qr");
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
        long deliveryStarted=-1;
        boolean setupError;
        PrivateKey device;
        long proofStart,probeAt,confirmed,proofStored;
        String evidence="NONE",firstDecision="NONE";
        int confirmCalls;
        Job(Course c,String id){this.c=c;this.id=id;}
        void prepare(Map<String,String> grant){
            ticket=grant;data=Check.packet(grant);
            tid=Check.bytes(grant,"tid");down=Check.bytes(grant,"down");rid=Wire.open(Check.bytes(grant,"up"),data,1).rid;
        }
        // Experiment only. Hold a single generator permit over the two dependent requests.
        // Neither the server's acceptance rules nor the number of possible requests change.
        Map<String,String> requestProof(String op,String body)throws Exception{
            return network==Network.PAIR80?c.node.exchangeWithPermit(c.url+op,token,body):
                c.node.exchange(c.url+op,token,body);
        }
        void prove()throws Exception{
            proofStart=t.elapsed();
            // The ticket is consumed immediately by CHECKIN. Wait only before asking for a nonce.
            if(network==Network.PACED80||network==Network.RETRY80){
                long left=Long.parseLong(ticket.get("probeAfterMs"))*1000-(t.elapsed()-granted);
                if(left>0)TimeUnit.MICROSECONDS.sleep(left);
            }
            if(network==Network.PAIR80)slots.acquire();
            try{
                var probe=requestProof("/probe","");
                probeAt=t.elapsed();
                var proof=ClassFixture.signUse(id,probe,device);
                String body=Form.encode(proof);
                long until=Long.parseLong(probe.get("until"));
                do {
                    confirmCalls++;
                    var reply=requestProof("/confirm",body);
                    evidence=reply.get("decision");
                    if(confirmCalls==1)firstDecision=evidence;
                    if(network!=Network.RETRY80||!evidence.equals("WAIT_NETWORK")||"REVIEW".equals(reply.get("action")))break;
                    int delay=ConfirmationRetry.pauseMillis(confirmCalls,until-t.getAsLong(),ThreadLocalRandom.current());
                    if(delay<0)break;
                    Thread.sleep(delay);
                }while(t.getAsLong()<until);
            }catch(Reject e){evidence="HTTP_"+e.code;}
            catch(IOException e){evidence="IO_"+e.getClass().getSimpleName();}
            finally{confirmed=t.elapsed();device=null;if(network==Network.PAIR80)slots.release();}
        }
        void act()throws Exception{
            try(var s=new DatagramSocket(new InetSocketAddress(InetAddress.getByName("127.0.0.1"),0))){
                s.connect(InetAddress.getByName("127.0.0.1"),c.node.host.port());
                ready.countDown();
                go.await();
                click=t.elapsed();
                try{
                    var entry=c.node.exchange(isOnline()?"/admit":c.url+"/admit",token,Form.encode(Map.of("qr",c.code)));
                    if(!c.sid.equals(entry.get("sid")))throw new AssertionError("wrong lesson");
                    prepare(entry);
                    granted=t.elapsed();
                    if(network==Network.DELIVER)deliver();
                    else send(s);
                }catch(Reject e){answer="HTTP_"+e.code;}
                catch(IOException e){answer="IO_"+e.getClass().getSimpleName();}
                finally{end=t.elapsed();}
                if(stamp>0)prove();
            }catch(SocketException e){
                setupError=true;ready.countDown();throw e;
            }
        }
        void deliver()throws Exception{
            String form=Form.encode(Map.of("frame",Federation.enc(data)));
            deliveryStarted=t.elapsed();
            var reply=c.node.exchange(c.url+"/deliver",token,form);
            var a=Wire.open(down,Federation.dec(reply.get("ack")),2);
            if(a==null||!Arrays.equals(a.tid,tid)||!Arrays.equals(a.rid,rid)||a.status!=Wire.RECORDED)
                throw new AssertionError("invalid HTTPS delivery");
            stamp=a.at;
            answer="DELIVERED";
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
            for(var j:jobs)futures.add(users.submit(()->{
                var keys=Check.key();var use=Check.key();
                j.token=j.c.node.user(j.id,false,j.c.subject,keys);
                j.device=use.getPrivate();String cert=Federation.enc(Wire.random(32));
                if(isOnline())j.c.node.api.bindDevice(j.id,keys.getPublic(),use.getPublic());
                else{
                    j.c.node.api.bind(j.id,keys.getPublic(),use.getPublic(),cert);
                    j.c.node.online.put(cert,j.c.area);
                }
                return null;
            }));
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
    }
    private void runTrial()throws Exception{
        long a=System.nanoTime();
        try{
            plan();
            System.out.printf(Locale.ROOT,"Prepared %s in %.2f s. Opening sockets.%n",run,(System.nanoTime()-a)/1e9);
            try(var pool=Executors.newVirtualThreadPerTaskExecutor()){
                var work=new ArrayList<Future<?>>();
                for(var j:jobs)work.add(pool.submit(()->{j.act();return null;}));
                boolean armed=ready.await(60,TimeUnit.SECONDS);
                t.start=System.nanoTime();go.countDown();
                if(!armed)throw new IllegalStateException("barrier timeout");
                for(var f:work)f.get(90,TimeUnit.SECONDS);
            }
            for(var node:nodes)node.stop();
            int duplicate=0,wrongClass=0,wrongTime=0,wrongSuccess=0;
            for(var c:courses){
                var b=c.node.book.handle(c.token,"GET",c.url,Map.of());
                var map=new HashMap<String,Long>();var supported=new HashSet<String>();
                for(String line:b.get("rows").split("\r\n")){
                    if(line.startsWith("sid,"))continue;
                    String[] x=line.split(",",5);
                    if(!x[0].equals(c.sid))wrongClass++;
                    long at=x[2].isEmpty()?0:BASE+Duration.between(LocalTime.of(8,0),LocalTime.parse(x[2])).toMillis();
                    if(map.put(x[1],at)!=null)duplicate++;
                    if(x[3].equals(evidenceLabel()))supported.add(x[1]);
                }
                for(var j:c.students){
                    if(!map.containsKey(j.id))wrongClass++;
                    j.stored=map.getOrDefault(j.id,0L);
                    j.proofStored=supported.contains(j.id)?1:0;
                    if(j.evidence.equals(evidenceLabel())&&j.proofStored==0)throw new AssertionError("lost support");
                    if(j.proofStored==1&&j.stored==0)throw new AssertionError("no receipt");
                    if(j.stamp>0&&j.stored==0)wrongSuccess++;
                    if(j.stamp>0&&j.stamp!=j.stored)wrongTime++;
                    // An HTTPS control produces no UDP sends. Check its own submission instant and stored path.
                    long sent=network==Network.DELIVER?j.deliveryStarted:j.first;
                    if(j.stored>0&&(sent<0||j.stored<BASE+sent/1000||j.stored>=Long.parseLong(j.ticket.get("expires"))))
                        wrongTime++;
                    if(j.stored>0&&network==Network.DELIVER){
                        var detail=c.node.book.handle(j.token,"GET",c.url+"/detail",Map.of());
                        if(j.sends!=0||!"HTTPS".equals(detail.get("via")))throw new AssertionError("delivery path");
                    }else if(j.stored>0&&j.sends==0)throw new AssertionError("no UDP sends");
                }
                if(map.size()!=100)wrongClass++;
            }
            var stat=new TreeMap<String,Integer>();
            try(var csv=new PrintWriter(new GZIPOutputStream(Files.newOutputStream(Path.of(run+".csv.gz"))))){
                csv.println(("session,student,start_us,ticket_us,first_send_us,last_send_us,result_us,sends,result,shown_ms,stored_ms,probe_us,decision_us,decision,supported_stored,first_decision,confirm_calls,deliver_start_us").replace("supported_stored",isOnline()?"signed_stored":"supported_stored"));
                for(var j:jobs){
                    csv.println(String.join(",",j.c.sid,j.id,""+j.click,""+j.granted,""+j.first,""+j.last,""+j.end,
                        ""+j.sends,j.answer,""+j.stamp,""+j.stored,""+j.probeAt,""+j.confirmed,j.evidence,""+j.proofStored,j.firstDecision,""+j.confirmCalls,""+j.deliveryStarted));
                    stat.merge(j.answer,1,Integer::sum);
                }
                csv.flush();if(csv.checkError())throw new IOException("results file");
            }
            long[] good=jobs.stream().filter(j->j.stamp>0).mapToLong(j->j.end).sorted().toArray();
            long[] fromGrant=jobs.stream().filter(j->j.stamp>0).mapToLong(j->j.end-j.granted).sorted().toArray();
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
            row.put("after_ticket95_us",""+q(fromGrant,.95));
            row.put("p50_us",""+q(good,.50));row.put("p95_us",""+q(good,.95));row.put("p99_us",""+q(good,.99));
            row.put("last_us",""+jobs.stream().mapToLong(j->j.end).max().orElse(0));row.put("outcomes",stat.toString().replace(",","|"));
            var seen=new TreeMap<String,Integer>();
            for(var j:jobs)seen.merge(j.evidence,1,Integer::sum);
            long[] both=jobs.stream().filter(j->j.stamp>0&&j.evidence.equals(evidenceLabel())).mapToLong(j->j.confirmed).sorted().toArray();
            long[] starts=jobs.stream().mapToLong(j->j.click).sorted().toArray();
            row.put(isOnline()?"signed_reopened":"supported_reopened",""+jobs.stream().filter(j->j.proofStored>0).count());
            row.put("both_confirmed",""+both.length);row.put("both50_us",""+q(both,.5));row.put("both95_us",""+q(both,.95));
            row.put("both99_us",""+q(both,.99));row.put("last_both_us",""+q(both,1));
            row.put("first_click_us",""+starts[0]);row.put("last_click_us",""+starts[n-1]);
            row.put("decision_outcomes",seen.toString().replace(",","|"));
            var snap=nodes.stream().map(v->v.host.stats()).toList();
            row.put("udp_read",""+snap.stream().mapToInt(Host.Stats::rx).sum());
            row.put("processed",""+snap.stream().mapToInt(Host.Stats::handled).sum());
            row.put("reply_tx",""+snap.stream().mapToInt(Host.Stats::replies).sum());
            row.put("q_drop",""+snap.stream().mapToInt(Host.Stats::dropped).sum());
            row.put("q_peak",""+snap.stream().mapToInt(Host.Stats::peak).max().orElse(0));
            row.put("q_max_us",""+snap.stream().mapToLong(Host.Stats::maxWaitUs).max().orElse(0L));
            row.put("rcvbuf",""+snap.getFirst().buffer());
            row.put("initial_wait",""+jobs.stream().filter(j->j.firstDecision.equals("WAIT_NETWORK")).count());
            row.put("extra_confirm",""+jobs.stream().mapToInt(j->Math.max(0,j.confirmCalls-1)).sum());
            if(jobs.stream().anyMatch(j->j.confirmCalls>3||j.confirmCalls>1&&
                (network!=Network.RETRY80||!j.firstDecision.equals("WAIT_NETWORK"))))
                throw new AssertionError("unexpected retry");
            String summary=String.join(",",row.keySet())+"\n"+String.join(",",row.values())+"\n";
            Files.writeString(Path.of(run+".csv"),summary);System.out.print(summary);
            if(network==Network.DELIVER&&(firsts.length!=0||
                    snap.stream().anyMatch(st->st.rx()!=0)))throw new AssertionError("unexpected UDP in HTTPS control");
            if(peak.get()>HTTPS_LIMIT)throw new AssertionError("HTTPS limit exceeded");
            if(duplicate+wrongClass+wrongTime+wrongSuccess!=0)throw new AssertionError("integrity");
        }finally{
            for(Node node:nodes)node.close();
        }
    }
    private static long q(long[] sorted,double p){return sorted.length==0?-1:sorted[(int)Math.ceil(sorted.length*p)-1];}
    public static void main(String[] args)throws Exception{
        Locale.setDefault(Locale.ROOT);
        if(args.length==0)new LoadTest(100,1,0,Network.ONLINE).runTrial();
        else new LoadTest(Integer.parseInt(args[0]),Integer.parseInt(args[1]),Integer.parseInt(args[2]),
            args.length>3?Network.valueOf(args[3]):Network.FAST).runTrial();
    }
}
