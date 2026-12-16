package ltm;
import java.util.*;
import java.util.concurrent.*;
import static java.util.concurrent.TimeUnit.SECONDS;
import static ltm.Check.*;
import static ltm.NetworkTest.*;

/** Paired event-order tests. The loss fixtures are strictly loopback. Server deadlines are unchanged. */
public final class OverlapTest {
    static Client connect(Fixture f,String id,Relay relay)throws Exception{
        var cl=new Client("127.0.0.1",f.host.http(),relay.port(),f.host.certificate());
        String nonce=cl.post("/challenge","user",id).get("nonce");
        cl.federate(Federation.assertion(id,nonce,"LOGIN",f.lab.t.now+30_000,
            f.lab.pairs.get(id),f.authority.getPrivate()));
        return cl;
    }
    static void bothLose(Relay.Case fault)throws Exception{
        try(var f=new Fixture();var x=new Relay(f.host,fault);var y=new Relay(f.host,fault);
            var workers=Executors.newVirtualThreadPerTaskExecutor()){
            var seq=connect(f,A,x);
            var async=connect(f,B,y);
            f.start(FIRST);
            var qr=f.who(GV).get(S+"/project").get("qr");
            var gx=seq.post(S+"/admit","qr",qr);
            var gy=async.post(S+"/admit","qr",qr);
            long original=f.lab.t.now;
            var dropped=new CountDownLatch(2);
            var closed=new CountDownLatch(1);
            // No retry is forwarded until the teacher has closed the class.
            x.firstEvent=y.firstEvent=()->{
                dropped.countDown();
                try{closed.await(6,SECONDS);}
                catch(InterruptedException e){Thread.currentThread().interrupt();}
            };
            PairFlow.Attempt u,v;
            try{
                u=PairFlow.start(workers,seq,gx,f.room,f.lab.pairs.get(A).getPrivate(),false);
                v=PairFlow.start(workers,async,gy,f.room,f.lab.pairs.get(B).getPrivate(),true);
                check(fault+" paired initial loss",dropped.await(3,SECONDS));
                check(fault+" independent room result before retry",v.room().get(2,SECONDS).equals("ROOM"));
                check(fault+" sequential branch has not started the proof",!u.room().isDone());
                check(fault+" both receipt branches still pending",!u.receipt().isDone()&&!v.receipt().isDone());
                check(fault+" distinct witnesses while open",seq.get(S+"/detail").get("room").equals("0")&&
                    Long.parseLong(async.get(S+"/detail").get("room"))==original);
                f.lab.t.now+=1000;
                f.closeRound();
            }finally{closed.countDown();}
            check(fault+" late sequential request is refused",u.room().get(8,SECONDS).equals("HTTP_409"));
            boolean recorded=fault==Relay.Case.DROP_ACK;
            for(var attempt:List.of(u,v)){
                var r=attempt.receipt().get(8,SECONDS);
                check(fault+" receipt result and original clock",r.at==(recorded?original:0)&&
                    r.status.equals(recorded?"ALREADY_RECORDED":"CLOSED"));
            }
            check(fault+" no changes to retries",x.sameBytes&&y.sameBytes&&x.requests>=2&&y.requests>=2);
            var sum=f.who(GV).get(S+"/summary");
            check(fault+" no new receipt due to room proof",sum.get("received").equals(recorded?"2":"0"));
            check(fault+" no inferred presence on either row",sum.get("present").equals("0")
                 &&sum.get("room").equals("1"));
            System.out.println("TRACE "+fault+" receipt_count="+sum.get("received")+" serial=HTTP_409 concurrent=ROOM");
        }
    }
    static void normal()throws Exception{
        try(var f=new Fixture();var workers=Executors.newVirtualThreadPerTaskExecutor()){
            f.start(FIRST);
            String code=f.who(GV).get(S+"/project").get("code");
            for(String id:List.of(A,B)){
                Client c=f.who(id);
                var v=PairFlow.start(workers,c,c.post(S+"/admit","code",code),f.room,
                    f.lab.pairs.get(id).getPrivate(),id.equals(B));
                var ack=v.receipt().get(5,SECONDS);
                check("clear path for "+id,ack.status.equals("RECORDED")&&ack.sends==1
                        &&v.room().get(5,SECONDS).equals("ROOM"));
            }
            var summary=f.who(GV).get(S+"/summary");
            check("two pairs are not two identity decisions",summary.get("received").equals("2")
                    &&summary.get("room").equals("2")&&summary.get("present").equals("0"));
        }
    }
    static void untrustedStation()throws Exception{
        try(var f=new Fixture();var workers=Executors.newVirtualThreadPerTaskExecutor()){
            f.start(FIRST);
            var c=f.who(A);
            var grant=c.post(S+"/admit","qr",f.who(GV).get(S+"/project").get("qr"));
            // A different station is reachable, but its key does not match the scheduled room.
            try(var other=new Room("A301")){
                var v=PairFlow.start(workers,c,grant,other,f.lab.pairs.get(A).getPrivate(),true);
                check("untrusted signer fails without hiding ACK",v.room().get(5,SECONDS).equals("HTTP_403")
                    &&v.receipt().get(5,SECONDS).status.equals("RECORDED"));
                var state=c.get(S+"/detail");
                check("signed receipt survives invalid witness",state.get("room").equals("0")
                    &&Long.parseLong(state.get("at"))>0);
            }
        }
    }
    public static void main(String[] args)throws Exception{
        bothLose(Relay.Case.DROP_ACK);
        bothLose(Relay.Case.DROP_CHECKIN);
        untrustedStation();
        normal();
        System.out.println("PASS overlap "+count);
    }
}
