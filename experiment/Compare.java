package ltm;

import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static ltm.Demo.ensure;

/** Fixed local comparison with fresh sessions in opposite orders for adjacent pairs. */
final class Compare {
    record Row(int clients,int round,String sid,String path,String student,long ticketUs,long deliveryUs,
               long totalUs,int reused,int stored,long at,long lookup) {}
    private record User(String id,Client app,Control.Link reference) {}
    private record Timing(long ticketUs,long deliveryUs,long totalUs,long at) {}

    private static Timing submit(User user,Host host,String path,String code,CyclicBarrier start,boolean udp)
            throws Exception {
        // Heat both cohorts equally, including the unused control connection in the UDP run.
        user.reference.prime();
        start.await(15,TimeUnit.SECONDS);
        long begin=System.nanoTime();
        var ticket=user.app.post(path+"/tickets","code",code);
        long got=System.nanoTime();
        byte[] tid=Check.bytes(ticket,"tid"),rid=Wire.random(16),down=Check.bytes(ticket,"down");
        byte[] packet=Wire.seal(Check.bytes(ticket,"up"),tid,rid,0,0);
        byte[] answer;
        if(udp){
            try(var s=new DatagramSocket(new InetSocketAddress("127.0.0.1",0))){
                s.connect(InetAddress.getByName("127.0.0.1"),host.port());
                s.setSoTimeout(8000);
                var recv=new DatagramPacket(new byte[Wire.REPLY+1],Wire.REPLY+1);
                s.send(new DatagramPacket(packet,packet.length));
                s.receive(recv);
                answer=Arrays.copyOf(recv.getData(),recv.getLength());
            }
        } else answer=user.reference.post(packet);
        Wire.Msg ack=Wire.open(down,answer,2);
        ensure(ack!=null && Arrays.equals(tid,ack.tid) && Arrays.equals(rid,ack.rid)
                    && ack.status==Wire.RECORDED && ack.at>0,"wrong first reply or lost receipt");
        long end=System.nanoTime();
        return new Timing((got-begin)/1000,(end-got)/1000,(end-begin)/1000,ack.at);
    }

    private static List<Row> batch(int round,boolean udp,List<User> users,Client teacher,
                                   Host host,ExecutorService workers,ExecutorService checks) throws Exception {
        int n=users.size();
        String name=udp?"UDP":"HTTPS",sid="B"+n+(udp?"U":"H")+round;
        String path="/sessions/"+sid;
        var roster=String.join(",",users.stream().map(User::id).toList());
        teacher.post("/sessions","sid",sid,"mode","SAMPLE","students",roster,"seconds","180");
        String code=teacher.get(path+"/code").get("code");
        var gate=new CyclicBarrier(n);
        var jobs=new ArrayList<Future<Timing>>();
        for(var u:users)jobs.add(workers.submit(()->submit(u,host,path,code,gate,udp)));
        var times=new ArrayList<Timing>();
        for(var j:jobs)times.add(j.get(35,TimeUnit.SECONDS));
        int stored=Integer.parseInt(teacher.get(path).get("logged"));
        teacher.post(path+"/close");
        var lookups=new ArrayList<Future<Long>>();
        for(var u:users)lookups.add(checks.submit(()->Long.parseLong(u.app.get(path+"/me").get("at"))));
        var rows=new ArrayList<Row>();
        for(int i=0;i<n;i++){
            var t=times.get(i);
            rows.add(new Row(n,round,sid,name,users.get(i).id,t.ticketUs,t.deliveryUs,t.totalUs,
                        udp?-1:(users.get(i).reference.reused()?1:0),stored,t.at,lookups.get(i).get(15,TimeUnit.SECONDS)));
        }
        System.out.printf("%s  ACK=%d  DB=%d%n",sid,times.size(),stored);
        return rows;
    }

    static List<Row> measure() throws Exception {
        Path folder=Files.createTempDirectory("ltm-comparison-");
        Auth auth=new Auth(System::currentTimeMillis);
        List<Row> output=new ArrayList<>();
        try(var book=new Book(folder.resolve("data"),UUID.randomUUID().toString(),auth,System::currentTimeMillis);
            Host host=new Host(book,auth,folder);
            var control=new Control(book,folder);
            var workers=Executors.newFixedThreadPool(100);
            var prep=Executors.newFixedThreadPool(6)){
            var instructor=Load.Identity.make("gv5",true);
            instructor.enroll(auth);
            Client teacher=instructor.connect(host);
            var accounts=new ArrayList<Future<User>>();
            for(int i=0;i<100;i++){
                var id=Load.Identity.make(Load.sv(i),false);
                accounts.add(prep.submit(()->{
                    id.enroll(auth);
                    return new User(id.id(),id.connect(host),control.new Link());
                }));
            }
            var people=new ArrayList<User>();
            for(var future:accounts)people.add(future.get(90,TimeUnit.SECONDS));
            for(int n:new int[]{40,100})for(int round=0;round<=4;round++){
                boolean first=round%2==0;
                for(boolean udp:new boolean[]{first,!first})
                    output.addAll(batch(round,udp,people.subList(0,n),teacher,host,workers,prep));
            }
        } finally {
            try(var files=Files.list(folder)){for(Path f:files.toList())Files.delete(f);}
            Files.delete(folder);
        }
        return output;
    }
}
