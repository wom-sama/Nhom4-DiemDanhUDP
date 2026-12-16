package ltm;

import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;
import static ltm.Reject.need;

/** Test server: never bind public interfaces. TLS trust is scoped to one run. */
final class Host implements AutoCloseable {
    interface Api {
        Map<String,String> call(String token,String method,String path,Map<String,String> fields);
    }
    private final Api extension;
    private final Book book;
    private final Auth auth;
    private final HttpsServer server;
    private final DatagramSocket udp;
    private final Thread listener,writer;
    private record Inbound(byte[] data,SocketAddress source,long enqueued){}
    private final ArrayBlockingQueue<Inbound> inbox;
    private volatile int rx,handled,replies,dropped,peak;
    // One FIFO writer per host. Capture the accepted prefix, not a moving "queue empty" test.
    private final Object fence=new Object();
    private long accepted,applied;
    private void enqueue(Inbound msg){
        synchronized(fence){
            if(!inbox.offer(msg)){dropped++;return;}
            accepted++;
            peak=Math.max(peak,inbox.size());
        }
    }
    private void applied(int n){
        synchronized(fence){applied+=n;fence.notifyAll();}
    }
    private void awaitPrefix(){
        long until=System.nanoTime()+2_000_000_000L;
        synchronized(fence){
            long target=accepted;
            while(applied<target){
                long left=until-System.nanoTime();
                need(left>0,503);
                try{TimeUnit.NANOSECONDS.timedWait(fence,left);}
                catch(InterruptedException ex){Thread.currentThread().interrupt();throw new Reject(503);}
            }
        }
    }
    private volatile long waitMax;
    private final int bufferBytes;
    private final boolean grouped;
    record Stats(int rx,int handled,int replies,int dropped,int peak,long maxWaitUs,int buffer){}
    Stats stats(){return new Stats(rx,handled,replies,dropped,peak,waitMax/1000,bufferBytes);}
    private final byte[] publicCert;
    private final ThreadPoolExecutor pool=new ThreadPoolExecutor(4,8,20,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(64),new ThreadPoolExecutor.CallerRunsPolicy());

    Host(Book book,Auth auth,Path folder)throws Exception{
        this(book,auth,folder,null);
    }
    Host(Book book,Auth auth,Path folder,Api extension)throws Exception{
        this(book,auth,folder,extension,0);
    }
    Host(Book book,Auth auth,Path folder,Api extension,int capacity)throws Exception{
        this(book,auth,folder,extension,capacity,false);
    }
    Host(Book book,Auth auth,Path folder,Api extension,int capacity,boolean grouped)throws Exception{
        need(capacity>=0&&capacity<=4096&&(!grouped||capacity>0),400);
        this.grouped=grouped;
        this.inbox=capacity==0?null:new ArrayBlockingQueue<>(capacity);
        this.extension=extension;
        this.book=book;this.auth=auth;
        String pass=Base64.getUrlEncoder().withoutPadding().encodeToString(Wire.random(32));
        KeyStore keys=localIdentity(folder,pass);
        publicCert=keys.getCertificate("loop").getEncoded();
        KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(keys,pass.toCharArray());
        SSLContext ctx=SSLContext.getInstance("TLSv1.3");
        ctx.init(km.getKeyManagers(),null,null);
        InetAddress loop=InetAddress.getByName("127.0.0.1");
        server=HttpsServer.create(new InetSocketAddress(loop,0),32);
        server.setHttpsConfigurator(new HttpsConfigurator(ctx){
            @Override public void configure(HttpsParameters p){
                var settings=ctx.getDefaultSSLParameters();
                settings.setProtocols(new String[]{"TLSv1.3"});p.setSSLParameters(settings);
            }
        });
        server.setExecutor(pool);
        server.createContext("/v2/",this::serve);
        udp=new DatagramSocket(new InetSocketAddress(loop,0));
        bufferBytes=udp.getReceiveBufferSize();
        writer=inbox==null?null:new Thread(this::writeLoop,"udp-writer");
        if(writer!=null){writer.setDaemon(true);writer.start();}
        listener=new Thread(this::listen,"udp-ltm");
        listener.setDaemon(true);
        listener.start();server.start();
    }

    private static KeyStore localIdentity(Path folder,String password)throws Exception{
        Path store=folder.resolve("server-"+UUID.randomUUID()+".p12");
        String exe=System.getProperty("os.name").startsWith("Windows")?"keytool.exe":"keytool";
        var builder=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin",exe).toString(),
                "-genkeypair","-alias","loop","-keyalg","EC","-groupname","secp256r1","-dname","CN=Group4Lab",
                "-validity","1","-ext","SAN=ip:127.0.0.1,ip:10.0.2.2","-ext","EKU=serverAuth",
                "-storetype","PKCS12","-keystore",store.toString(),"-storepass:env","LAB_STORE","-noprompt");
        builder.environment().put("LAB_STORE",password);
        builder.redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD);
        try {
            var proc=builder.start();
            if(!proc.waitFor(35,TimeUnit.SECONDS)){
                proc.destroyForcibly();throw new IOException("keytool timeout");
            }
            if(proc.exitValue()!=0)throw new IOException("keytool certificate failure");
            return KeyStore.getInstance(store.toFile(),password.toCharArray());
        }finally{Files.deleteIfExists(store);}
    }

    private void listen(){
        byte[] data=new byte[Wire.REQUEST+1];
        while(!udp.isClosed()){
            try{
                DatagramPacket p=new DatagramPacket(data,data.length);
                udp.receive(p);
                if(p.getLength()!=Wire.REQUEST)continue;
                var msg=new Inbound(Arrays.copyOf(data,p.getLength()),p.getSocketAddress(),System.nanoTime());
                if(inbox==null)process(msg);
                else enqueue(msg);
                rx++;
            }catch(IOException e){
                if(!udp.isClosed())System.err.println("UDP I/O failure");
            }
        }
    }
    private void process(Inbound msg)throws IOException{
        waitMax=Math.max(waitMax,System.nanoTime()-msg.enqueued);
        byte[] reply=book.udp(msg.data);
        handled++;
        if(inbox!=null)applied(1);
        if(reply!=null){udp.send(new DatagramPacket(reply,reply.length,msg.source));replies++;}
    }
    private void writeLoop(){
        while(!udp.isClosed()){
            try{
                Inbound msg=inbox.poll(100,TimeUnit.MILLISECONDS);
                if(msg==null)continue;
                if(!grouped){process(msg);continue;}
                var packets=new ArrayList<Inbound>(32);
                packets.add(msg);
                inbox.drainTo(packets,31); // no extra timer while waiting for a group to fill
                waitMax=Math.max(waitMax,System.nanoTime()-msg.enqueued);
                byte[][] data=book.group(packets.stream().map(Inbound::data).toList());
                handled+=data.length;
                applied(packets.size());
                for(int i=0;i<data.length;i++){
                    if(data[i]==null)continue;
                    udp.send(new DatagramPacket(data[i],data[i].length,packets.get(i).source));replies++;
                }
            }catch(InterruptedException e){Thread.currentThread().interrupt();return;}
            catch(IOException e){if(!udp.isClosed())System.err.println("UDP reply I/O failure");}
        }
    }
    private Map<String,String> route(HttpExchange x,String path)throws IOException{
        String method=x.getRequestMethod();
        need(method.equals("POST")||method.equals("GET"),405);
        need(x.getRequestURI().getRawQuery()==null,400);
        byte[] raw=x.getRequestBody().readNBytes(8193);
        need(raw.length<=8192,413);
        if(method.equals("POST"))need(Form.MIME.equals(x.getRequestHeaders().getFirst("Content-Type")),415);
        else need(raw.length==0,400);
        Map<String,String> f=Form.parse(new String(raw,StandardCharsets.UTF_8));
        if(path.equals("/challenge")||path.equals("/login")){
            need(method.equals("POST"),405);
            String who=f.get("user");
            need(who!=null&&who.matches("[a-zA-Z][a-zA-Z0-9.]{1,23}"),400);
            if(path.equals("/challenge")){
                need(f.size()==1,400);return Map.of("nonce",auth.challenge(who));
            }
            need(f.keySet().equals(Set.of("user","password","nonce","signature")),400);
            String token=auth.login(who,f.get("password"),f.get("nonce"),f.get("signature"));
            return Map.of("token",token);
        }
        if(extension!=null&&path.equals("/campus/identity"))
            return extension.call("",method,path,f);
        var all=x.getRequestHeaders().get("Authorization");
        need(all!=null && all.size()==1 && all.getFirst().matches("Bearer [A-Za-z0-9_-]{43}"),401);
        String t=all.getFirst().substring(7);
        if(path.equals("/logout")){
            need(method.equals("POST")&&f.isEmpty(),400);
            auth.logout(t);return Map.of("state","LOGGED_OUT");
        }
        if(inbox!=null&&method.equals("POST")&&path.matches("/sessions/[A-Z][A-Z0-9]{2,15}/close")){
            need(auth.require(t).teacher(),403);
            awaitPrefix(); // Never hold the database monitor while waiting for the writer.
        }
        return extension==null?book.handle(t,method,path,f):extension.call(t,method,path,f);
    }

    private void serve(HttpExchange x)throws IOException{
        try(x){
            String path=x.getRequestURI().getRawPath().substring(3);
            int status=path.equals("/sessions")?201:200;
            String type=Form.MIME;
            String body;
            try{
                var answer=route(x,path);
                if(path.endsWith("/export")){
                    body=answer.get("csv");type="text/csv; charset=utf-8";
                }else body=Form.encode(answer);
            }catch(Reject e){status=e.code;body="error="+status;}
            catch(RuntimeException e){status=500;body="error=500";System.err.println("Unexpected API error: "+e.getClass().getSimpleName());}
            byte[] data=body.getBytes(StandardCharsets.UTF_8);
            x.getResponseHeaders().set("Content-Type",type);
            x.getResponseHeaders().set("Cache-Control","no-store");
            x.getResponseHeaders().set("X-Content-Type-Options","nosniff");
            x.sendResponseHeaders(status,data.length);
            x.getResponseBody().write(data);
        }
    }

    int http(){return server.getAddress().getPort();}
    int port(){return udp.getLocalPort();}
    byte[] certificate(){return publicCert.clone();}
    @Override public void close(){
        udp.close();server.stop(0);pool.shutdown();
        try{
            listener.join(3000);
            if(writer!=null)writer.join(3000);
            if(!pool.awaitTermination(10,TimeUnit.SECONDS)||listener.isAlive()||writer!=null&&writer.isAlive())throw new IllegalStateException("shutdown timeout");
        }catch(InterruptedException ex){Thread.currentThread().interrupt();throw new IllegalStateException(ex);}
    }
}
