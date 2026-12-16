package ltm;

import java.io.IOException;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

/** Only a test fixture. Synthetic loopback delays and drops, no packet capture or external endpoints. */
final class Relay implements AutoCloseable {
    enum Case { CLEAR, DROP_ACK, DROP_CHECKIN, ACK_BLACKOUT, NO_UDP, JITTER, BAD_ACK, REORDER }
    private final Case scenario;
    // Tests may restore delivery without changing the client's session, key or destination.
    private volatile boolean resumed;
    void resumeUdp(){
        if(scenario!=Case.NO_UDP)throw new IllegalStateException("NO_UDP only");
        resumed=true;
    }
    private final DatagramSocket local;
    private final InetSocketAddress host;
    private final Thread worker;
    private final ScheduledExecutorService delays=Executors.newSingleThreadScheduledExecutor();
    volatile boolean sameBytes=true;
    volatile int requests,replies;
    volatile long firstTime,secondTime;
    volatile boolean fault;
    volatile Runnable firstEvent=()->{};
    private byte[] first,held;
    private final boolean reverseAcks;
    Relay(Host server,Case scenario)throws Exception{this(server,scenario,false);}
    Relay(Host server,Case scenario,boolean reverseAcks)throws Exception{
        this.scenario=scenario;
        this.reverseAcks=reverseAcks;
        if(reverseAcks&&scenario!=Case.REORDER)throw new IllegalArgumentException("REORDER only");
        InetAddress loop=InetAddress.getByName("127.0.0.1");
        local=new DatagramSocket(new InetSocketAddress(loop,0));
        host=new InetSocketAddress(loop,server.port());
        worker=new Thread(this::loop,"test-relay");
        worker.setDaemon(true);worker.start();
    }
    int port(){return local.getLocalPort();}
    private void deliver(byte[] data,SocketAddress to,int ms){
        delays.schedule(()->{
            try{local.send(new DatagramPacket(data,data.length,to));}
            catch(IOException e){if(!local.isClosed())fault=true;}
        },ms,TimeUnit.MILLISECONDS);
    }
    private void loop(){
        SocketAddress client=null;
        while(!local.isClosed()){
            var p=new DatagramPacket(new byte[100],100);
            try{local.receive(p);}catch(IOException e){if(!local.isClosed())fault=true;return;}
            byte[] data=Arrays.copyOf(p.getData(),p.getLength());
            if(host.equals(p.getSocketAddress())){
                replies++;
                if(reverseAcks&&replies==1){held=data;continue;}
                if(reverseAcks&&replies==2){
                    deliver(data,client,0);deliver(held,client,80);held=null;continue;
                }
                if(scenario==Case.DROP_ACK&&replies==1){firstEvent.run();continue;}
                if(scenario==Case.ACK_BLACKOUT)continue;
                if(scenario==Case.BAD_ACK&&replies==1)data[40]^=1;
                int delay=scenario==Case.JITTER?230:scenario==Case.REORDER?(replies==1?1450:670):0;
                if(client!=null)deliver(data,client,delay);
            }else{
                client=p.getSocketAddress();
                requests++;
                if(first==null){first=data;firstTime=System.nanoTime();}
                else if(!Arrays.equals(data,first))sameBytes=false;
                if(requests==2)secondTime=System.nanoTime();
                if(scenario==Case.NO_UDP&&!resumed)continue;
                if(scenario==Case.DROP_CHECKIN&&requests==1){firstEvent.run();continue;}
                deliver(data,host,scenario==Case.JITTER?130:0);
            }
        }
    }
    @Override public void close()throws Exception{
        local.close();worker.join(1000);delays.shutdownNow();delays.awaitTermination(1,TimeUnit.SECONDS);
        if(fault||worker.isAlive())throw new AssertionError("relay failed");
    }
}
