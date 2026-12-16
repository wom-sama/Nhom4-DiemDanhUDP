package ltm;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import static ltm.Check.*;
import static ltm.Federation.enc;

/**
 * Real loopback sockets. Deliberately varies the UDP peer independently of
 * account, key and ticket. This is not a test on a carrier or campus network.
 */
public final class RoutesTest {
    static final String SID="DAY", S="/sessions/"+SID;
    static DatagramSocket peer(String ip,int port)throws Exception{
        var socket=new DatagramSocket(new InetSocketAddress(ip,0));
        socket.connect(InetAddress.getByName("127.0.0.1"),port);
        socket.setSoTimeout(1500);
        return socket;
    }
    static Wire.Msg send(DatagramSocket s,Map<String,String> g,byte[] data)throws Exception{
        s.send(new DatagramPacket(data,data.length));
        var response=new DatagramPacket(new byte[Wire.REPLY+1],Wire.REPLY+1);
        s.receive(response);
        if(response.getLength()!=Wire.REPLY)throw new AssertionError("truncated response");
        var ack=Wire.open(bytes(g,"down"),Arrays.copyOf(response.getData(),response.getLength()),2);
        if(ack==null||!Arrays.equals(ack.tid,bytes(g,"tid"))||
                !Arrays.equals(ack.rid,Wire.open(bytes(g,"up"),data,1).rid))
            throw new AssertionError("wrong receipt");
        return ack;
    }
    static Client signIn(ClassFixture f,Host host,String id,int port)throws Exception{
        var c=new Client("127.0.0.1",host.http(),port,host.certificate());
        var pair=key();var use=key();
        String pass=UUID.randomUUID().toString();
        f.auth.enroll(id,id.equals("Teacher"),"S5",pass,pair.getPublic());
        if(!id.equals("Teacher")){
            f.api.bindDevice(id,pair.getPublic(),use.getPublic());
            f.phones.put(id,new ClassFixture.Phone(pair,use,null));
        }
        c.login(id,pass,pair.getPrivate());
        return c;
    }
    static void sign(ClassFixture f,Client c,String id,long at){
        var p=c.post(S+"/probe");
        c.confirmUse(SID,at,f.signUse(id,p)); // discard reply and reconcile
        check("recover a lost confirm reply "+id,c.reconcileUse(SID,at).get("decision").equals("SIGNED"));
        check("wrong receipt not substituted "+id,c.reconcileUse(SID,at+1).get("decision").equals("UNCERTAIN"));
    }
    public static void main(String[] args)throws Exception{
        try(var f=new ClassFixture(0,true)){
            Client a;
            try(var host=new Host(f.book,f.auth,f.dir,f.api,4096,true);
                var noUdp=new Relay(host,Relay.Case.NO_UDP);
                var first=peer("127.0.0.1",host.port());
                var changed=peer("127.0.0.2",host.port())){
                var teacher=signIn(f,host,"Teacher",host.port());
                a=signIn(f,host,"Alpha",host.port());
                var b=signIn(f,host,"Beta",host.port());
                var c=signIn(f,host,"Gamma",noUdp.port());
                var d=signIn(f,host,"Delta",host.port());
                var path=f.dir.resolve("roster.csv");
                Files.writeString(path,"student\nAlpha\nBeta\nGamma\nDelta\n");
                var roster=LocalRoster.read(path,f.auth,"S5");
                Files.delete(path);
                f.api.schedule(SID,"TERM","S5","Teacher",f.t.now,600,"A301",roster);
                teacher.post("/campus/"+SID+"/open");
                var display=teacher.get(S+"/project");
                var g=a.post("/admit","qr",display.get("qr"));var frame=packet(g);
                var h=b.post("/admit","code",display.get("code"));var other=packet(h);
                var r1=send(first,g,frame);f.t.now+=100;
                var r2=send(first,h,other);
                check("two people share one source address and port",r1.status==Wire.RECORDED&&
                    r2.status==Wire.RECORDED&&r2.at==r1.at+100);
                check("two receipts under distinct identities",teacher.get(S).get("logged").equals("2")&&
                    a.get(S+"/me").get("at").equals(""+r1.at)&&b.get(S+"/me").get("at").equals(""+r2.at));
                f.t.now+=1200;
                var r3=send(changed,g,frame);
                check("retransmission from another source IP and port preserves first time",
                    !first.getLocalAddress().equals(changed.getLocalAddress())&&first.getLocalPort()!=changed.getLocalPort()
                    &&r3.status==Wire.ALREADY_RECORDED&&r3.at==r1.at);
                check("QR and digits both resolved on server",g.get("sid").equals(h.get("sid"))
                    &&a.get(S+"/detail").get("entry").equals("QR")&&b.get(S+"/detail").get("entry").equals("CODE6"));
                expect("other account cannot use HTTPS fallback on a captured CHECKIN",403,
                    ()->b.post(S+"/deliver","frame",enc(frame)));
                sign(f,a,"Alpha",r1.at);sign(f,b,"Beta",r2.at);
                var cg=c.post("/admit","code",display.get("code"));
                var recovered=c.send(cg.get("sid"),cg);
                check("blocked UDP triggers authenticated lookup then one HTTPS delivery",
                    recovered.sends==3&&noUdp.requests==3&&recovered.status.equals("HTTPS_DELIVERED")
                    &&c.get(S+"/detail").get("via").equals("HTTPS"));
                sign(f,c,"Gamma",recovered.at);
                var lost=d.post("/admit","qr",display.get("qr"));
                byte[] late=packet(lost);
                f.t.now+=10_000;
                check("new request at ticket expiry cannot backdate attendance",
                    send(changed,lost,late).status==Wire.TICKET_EXPIRED&&d.get(S+"/me").get("at").equals("0"));
                teacher.post(S+"/close");
                var list=teacher.get(S+"/exceptions");
                check("three digital, one missing, no presumed absences",list.get("signedCount").equals("3")
                    &&list.get("missingCount").equals("1")&&list.get("reviewIds").isEmpty());
                check("both signed and no-record states survive a switch",a.get(S+"/detail").get("decision").equals("SIGNED")
                    &&d.get(S+"/detail").get("decision").equals("NO_RECORD"));
            }
            check("no reachable endpoint means unknown, never absent or present",a.reconcile(SID,3).status.equals("UNCERTAIN"));
        }
        System.out.println("PASS routes "+count);
    }
}
