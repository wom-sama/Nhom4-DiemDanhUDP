package ltm;
import java.net.*;
import java.util.*;
import static ltm.Check.*;

public final class QueueTest {
    public static void main(String[] args)throws Exception{
        try(var x=new Lab()){
            x.add("gv5",true,"S5");x.add("SV01",false,"S5");x.add("SV02",false,"S5");x.add("SV03",false,"S5");
            x.create("SV01,SV02,SV03","FULL");
            var first=x.ticket("SV01"); var second=x.ticket("SV02"); var third=x.ticket("SV03");
            try(var host=new Host(x.book,x.auth,x.folder,null,4);var socket=new DatagramSocket()){
                socket.connect(InetAddress.getByName("127.0.0.1"),host.port());
                var a=packet(first);
                var b=packet(second);
                var c=packet(third);
                synchronized(x.book){
                    for(int i=0;i<16;i++)socket.send(new DatagramPacket(a,a.length));
                    long deadline=System.nanoTime()+2_000_000_000L;
                    while(host.stats().rx()<16&&System.nanoTime()<deadline)Thread.sleep(5);
                    var stat=host.stats();
                    check("reader independent of writer lock",stat.rx()==16);
                    check("queue stays bounded; drops accounted",stat.peak()==4&&stat.dropped()>=11);
                    socket.setSoTimeout(80);
                    try{socket.receive(new DatagramPacket(new byte[72],72));throw new AssertionError("early ack");}
                    catch(SocketTimeoutException e){check("no acknowledgement before Book lock and commit",true);}
                }
                socket.setSoTimeout(3000);
                var d=new DatagramPacket(new byte[72],72);socket.receive(d);
                var reply=Wire.open(bytes(first,"down"),Arrays.copyOf(d.getData(),d.getLength()),2);
                check("positive ACK after release",reply!=null&&reply.status==1);
                long deadline=System.nanoTime()+2_000_000_000L;
                while(host.stats().handled()+host.stats().dropped()<16&&System.nanoTime()<deadline)Thread.sleep(5);
                check("burst replay leaves one receipt",x.get("gv5","").get("logged").equals("1"));
                try(var client=new DatagramSocket()){
                    client.connect(InetAddress.getByName("127.0.0.1"),host.port());client.setSoTimeout(3000);
                    synchronized(x.book){
                        client.send(new DatagramPacket(b,b.length));
                        deadline=System.nanoTime()+2_000_000_000L;
                        while(host.stats().rx()<17&&System.nanoTime()<deadline)Thread.sleep(5);
                        x.t.now+=10000;
                    }
                    d.setLength(72);client.receive(d);
                    var late=Wire.open(bytes(second,"down"),Arrays.copyOf(d.getData(),d.getLength()),2);
                    check("expiry at processing, never at enqueue",late!=null&&late.status==Wire.TICKET_EXPIRED&&late.at==0);
                    x.post("gv5","/close");client.send(new DatagramPacket(c,c.length));
                    d.setLength(72);client.receive(d);
                    check("closed session wins over expired ticket",
                        Wire.open(bytes(third,"down"),Arrays.copyOf(d.getData(),d.getLength()),2).status==Wire.CLOSED);
                    x.t.now+=15000;
                    check("no ACK after grace even before next sweep",x.book.udp(a)==null);
                }
            }
        }
        try(var x=new Lab()){
            x.add("gv5",true,"S5");x.add("SV01",false,"S5");x.add("SV02",false,"S5");
            x.create("SV01,SV02","FULL");
            var first=x.ticket("SV01"); var second=x.ticket("SV02");
            byte[] a=packet(first),b=packet(second);
            byte[] corrupt=a.clone();corrupt[55]^=1;
            var batch=List.of(a,b,corrupt,a,new byte[0]);
            String url="jdbc:h2:file:"+x.folder.resolve("journal").toAbsolutePath()+";CIPHER=AES";
            try(var db=java.sql.DriverManager.getConnection(url,"lab",x.secret+" "+x.secret);var st=db.createStatement()){
                st.execute("ALTER TABLE receipts ADD CONSTRAINT fail_second CHECK (student<>'SV02')");
                var failed=x.book.group(batch);
                check("failed second write means zero ACKs and zero persisted rows",
                    Arrays.stream(failed).allMatch(Objects::isNull)&&x.get("gv5","").get("logged").equals("0"));
                st.execute("ALTER TABLE receipts DROP CONSTRAINT fail_second");
            }
            var retry=x.book.group(batch);
            check("only authentic frames produce ACKs",retry[0]!=null&&retry[1]!=null&&retry[2]==null&&retry[3]!=null&&retry[4]==null);
            var one=Wire.open(bytes(first,"down"),retry[0],2);var dupe=Wire.open(bytes(first,"down"),retry[3],2);
            check("same batch duplicate returns original timestamp",one.status==1&&dupe.status==2&&one.at==dupe.at);
            x.reopen();
            check("only two durable rows after group retry",x.get("gv5","").get("logged").equals("2"));
            expect("batch upper bound",400,()->x.book.group(Collections.nCopies(33,a)));
        }
        System.out.println("PASS queue "+count);
    }
}
