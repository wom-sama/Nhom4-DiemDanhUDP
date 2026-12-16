package ltm;

import java.net.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import static ltm.Demo.ensure;

/** Local, fixed-size exercise against an embedded server. No externally configurable target. */
public final class Load {
    private final int STUDENTS,DUPLICATES,SAMPLE,ROUNDS;
    private final String prefix;
    private Load(boolean large){
        STUDENTS=large?100:40;DUPLICATES=large?10:5;SAMPLE=STUDENTS/5;ROUNDS=large?3:5;
        prefix=large?"100-":"";
    }
    record Identity(String id,String pass,java.security.KeyPair keys,boolean teacher){
        static Identity make(String id,boolean instructor)throws Exception{
            return new Identity(id,UUID.randomUUID().toString(),Check.key(),instructor);
        }
        void enroll(Auth auth){auth.enroll(id,teacher,"S5",pass,keys.getPublic());}
        Client connect(Host host)throws Exception{
            var c=new Client("127.0.0.1",host.http(),host.port(),host.certificate());
            c.login(id,pass,keys.getPrivate());return c;
        }
    }
    record Timing(int who,long first,long replay){}
    Timing exchange(Host h,int index,Map<String,String> ticket,CyclicBarrier ready)throws Exception{
        byte[] packet=Check.packet(ticket);
        byte[] down=Check.bytes(ticket,"down"),tid=Check.bytes(ticket,"tid");
        byte[] rid=Wire.open(Check.bytes(ticket,"up"),packet,1).rid;
        try(var socket=new DatagramSocket()){
            socket.connect(InetAddress.getByName("127.0.0.1"),h.port());socket.setSoTimeout(4000);
            ready.await(6,TimeUnit.SECONDS);
            long[] times=new long[2];long first=0;
            for(int i=0;i<(index<DUPLICATES?2:1);i++){
                var response=new DatagramPacket(new byte[72],72);
                long start=System.nanoTime();
                socket.send(new DatagramPacket(packet,packet.length));
                socket.receive(response);
                Wire.Msg ack=Wire.open(down,Arrays.copyOf(response.getData(),response.getLength()),2);
                times[i]=(System.nanoTime()-start)/1000;
                ensure(ack!=null&&Arrays.equals(tid,ack.tid)&&Arrays.equals(rid,ack.rid)&&ack.status==i+1,"ACK mismatch");
                if(i==0)first=ack.at;
                ensure(first==ack.at&&first>0,"time changed on replay");
            }
            return new Timing(index,times[0],times[1]);
        }
    }
    static long quantile(List<Long> data,double q){
        return data.stream().sorted().toList().get((int)Math.ceil(data.size()*q)-1);
    }
    static long bytes(Path db)throws Exception{return Files.size(db.resolve("state.mv.db"));}
    static String sv(int i){return String.format(Locale.ROOT,"SV%02d",i+1);}
    public static void main(String[] args)throws Exception{
        new Load(args.length==1&&args[0].equals("hundred")).run();
    }
    private void run()throws Exception{
        var folder=Files.createTempDirectory("ltm-capacity-");
        Files.createDirectories(Path.of("evidence"));
        var auth=new Auth(System::currentTimeMillis);
        List<Long> samples=new ArrayList<>(),replays=new ArrayList<>();
        List<String> raw=new ArrayList<>(List.of("round,student,first_udp_us,duplicate_udp_us"));
        List<String> results=new ArrayList<>(List.of("round,first_acks,replays,db_rows,verified,unchecked,first_p50_us,first_p95_us,first_max_us,db_open_bytes"));
        try{
            try(var book=new Book(folder.resolve("state"),UUID.randomUUID().toString(),auth,System::currentTimeMillis);
                Host host=new Host(book,auth,folder);
                var threads=Executors.newFixedThreadPool(STUDENTS);
                var web=Executors.newFixedThreadPool(6)){
                var teacher=Identity.make("gv5",true);teacher.enroll(auth);var gv=teacher.connect(host);
                var futures=new ArrayList<Future<Client>>();
                var roster=new StringJoiner(",");
                for(int i=0;i<STUDENTS;i++){
                    var id=Identity.make(sv(i),false);
                    roster.add(id.id);
                    futures.add(web.submit(()->{id.enroll(auth);return id.connect(host);}));
                }
                Map<String,Client> clients=new LinkedHashMap<>();
                for(int i=0;i<STUDENTS;i++)clients.put(sv(i),futures.get(i).get(60,TimeUnit.SECONDS));
                for(int round=0;round<=ROUNDS;round++){
                    String id="LTM"+(STUDENTS+round),s="/sessions/"+id;
                    gv.post("/sessions","sid",id,"students",roster.toString(),"mode","SAMPLE","seconds","600");
                    String code=gv.get(s+"/code").get("code");
                    var requests=new ArrayList<Future<Map<String,String>>>();
                    for(var c:clients.values())requests.add(web.submit(()->c.post(s+"/tickets","code",code)));
                    var grants=new ArrayList<Map<String,String>>();
                    for(var t:requests)grants.add(t.get(10,TimeUnit.SECONDS));
                    var gate=new CyclicBarrier(STUDENTS);
                    var replies=new ArrayList<Future<Timing>>();
                    for(int i=0;i<STUDENTS;i++){
                        int index=i;
                        replies.add(threads.submit(()->exchange(host,index,grants.get(index),gate)));
                    }
                    List<Long> times=new ArrayList<>();int repeat=0;
                    for(var r:replies){
                        Timing t=r.get(10,TimeUnit.SECONDS);
                        times.add(t.first);
                        if(t.replay>0)repeat++;
                        if(round>0){
                            raw.add(round+","+sv(t.who)+","+t.first+","+(t.replay>0?t.replay:""));
                            samples.add(t.first);
                            if(t.replay>0)replays.add(t.replay);
                        }
                    }
                    String logged=gv.get(s).get("logged");
                    ensure(logged.equals(""+STUDENTS)&&repeat==DUPLICATES,"wrong receipt count");
                    gv.post(s+"/close");
                    var choice=gv.post(s+"/sample","size",""+SAMPLE,"headcount",""+STUDENTS);
                    var selected=Set.of(choice.get("sample").split(","));
                    ensure(selected.size()==SAMPLE&&choice.get("mode").equals("SAMPLE"),"invalid sample size");
                    for(String student:selected){
                        String pin=clients.get(student).post(s+"/proof").get("pin");
                        gv.post(s+"/review","student",student,"decision","VERIFIED","pin",pin,
                                "seen","yes","reason","Đối chiếu giả lập","version",gv.get(s).get("version"));
                    }
                    gv.post(s+"/finalize","confirm",id,"version",gv.get(s).get("version"));
                    String csv=gv.get(s+"/export").get("csv");
                    long checked=csv.lines().filter(row->row.contains(",VERIFIED,")).count();
                    long untouched=csv.lines().filter(row->row.contains(",UNCHECKED,")).count();
                    ensure(checked==SAMPLE && untouched==STUDENTS-SAMPLE && csv.lines().count()==STUDENTS+1,"wrong review outcomes");
                    var line=String.join(",",round==0?"warmup":""+round,""+times.size(),""+repeat,
                        logged,""+checked,""+untouched,""+quantile(times,.50),""+quantile(times,.95),
                        ""+Collections.max(times),""+bytes(folder));
                    results.add(line);System.out.println(line);
                    if(round==1)Files.writeString(Path.of("evidence/"+id+".csv"),csv,StandardCharsets.UTF_8);
                }
            }
            results.add("pooled,"+samples.size()+","+replays.size()+","+ROUNDS*STUDENTS+","+ROUNDS*SAMPLE+","+
                 ROUNDS*(STUDENTS-SAMPLE)+","+quantile(samples,.50)+","+quantile(samples,.95)+","+
                 Collections.max(samples)+",");
            Files.write(Path.of("evidence",prefix+"load.csv"),results,StandardCharsets.UTF_8);
            Files.write(Path.of("evidence",prefix+"rtt.csv"),raw,StandardCharsets.UTF_8);
            List<String> run=List.of("JVM="+System.getProperty("java.version"),
                "max_heap_bytes="+Runtime.getRuntime().maxMemory(),
                "n_first_measured="+samples.size(),"n_duplicate_measured="+replays.size(),
                "first_p50_us="+quantile(samples,.50),"first_p95_us="+quantile(samples,.95),
                "first_max_us="+Collections.max(samples),"replay_p95_us="+quantile(replays,.95),
                "db_closed_bytes_including_warmup="+bytes(folder));
            Files.write(Path.of("evidence",prefix+"load.txt"),run,StandardCharsets.UTF_8);
            run.forEach(System.out::println);
        }finally{
            try(var files=Files.list(folder)){for(Path f:files.toList())Files.delete(f);}
            Files.delete(folder);
        }
    }
}
