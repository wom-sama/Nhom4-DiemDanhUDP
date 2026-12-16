package ltm;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.CertificateFactory;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import javax.net.ssl.*;

/** Java client shared by the desktop tests and the Android test APK. One instance per user. */
final class Client {
    static final class Result {
        final String status;
        final long at;
        final int sends;
        Result(String s,long a,int n){status=s;at=a;sends=n;}
    }
    private final String host;
    private final int httpsPort,udpPort;
    private final SSLSocketFactory tls;
    private String token;
    private volatile DatagramSocket waiting;
    private volatile boolean cancelled;
    // Count down from the start of /admit. This is a conservative hint, never a server timestamp.
    private String lastTicket;
    private long admitStart;

    Client(String address,int httpsPort,int udpPort,byte[] cert)throws Exception{
        if(!address.equals("127.0.0.1")&&!address.equals("10.0.2.2"))throw new IllegalArgumentException("lab only");
        this.host=address;this.httpsPort=httpsPort;this.udpPort=udpPort;
        KeyStore ks=KeyStore.getInstance(KeyStore.getDefaultType());ks.load(null);
        ks.setCertificateEntry("loop",CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(cert)));
        TrustManagerFactory tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tm.init(ks);
        SSLContext ctx=SSLContext.getInstance("TLSv1.3");
        ctx.init(null,tm.getTrustManagers(),null);
        tls=ctx.getSocketFactory();
    }

    void login(String user,String password,PrivateKey key)throws GeneralSecurityException{
        token=null;
        String nonce=post("/challenge","user",user).get("nonce");
        Signature signer=Signature.getInstance("SHA256withECDSA");
        signer.initSign(key);signer.update(("LTM2\n"+user+"\n"+nonce).getBytes(StandardCharsets.UTF_8));
        String proof=Base64.getUrlEncoder().withoutPadding().encodeToString(signer.sign());
        token=post("/login","user",user,"password",password,"nonce",nonce,"signature",proof).get("token");
    }
    void federate(Map<String,String> assertion){
        token=null;
        token=raw("POST","/campus/identity",Form.encode(assertion)).get("token");
    }
    void cancel(){cancelled=true;DatagramSocket s=waiting;if(s!=null)s.close();}
    void logout(){
        cancel();
        try{post("/logout");}finally{token=null;}
    }
    Map<String,String> get(String path){return raw("GET",path,"");}
    Map<String,String> post(String path,String... pairs){
        Map<String,String> m=new LinkedHashMap<>();
        for(int i=0;i<pairs.length;i+=2){
            if(m.put(pairs[i],pairs[i+1])!=null)throw new IllegalArgumentException("duplicate field");
        }
        long start=System.nanoTime();
        Map<String,String> fields=raw("POST",path,Form.encode(m));
        if(path.endsWith("/admit")&&fields.containsKey("budgetMs")){
            admitStart=start;
            lastTicket=fields.get("tid");
        }
        return fields;
    }
    Map<String,String> raw(String method,String path,String body){
        HttpsURLConnection c=null;
        try {
            URL url=URI.create("https://"+host+":"+httpsPort+"/v2"+path).toURL();
            c=(HttpsURLConnection)url.openConnection(Proxy.NO_PROXY);
            c.setSSLSocketFactory(tls);c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(4000);c.setReadTimeout(8000);
            c.setRequestMethod(method);c.setUseCaches(false);
            if(token!=null)c.setRequestProperty("Authorization","Bearer "+token);
            if(method.equals("POST")){
                c.setDoOutput(true);
                byte[] bytes=body.getBytes(StandardCharsets.UTF_8);
                c.setFixedLengthStreamingMode(bytes.length);
                c.setRequestProperty("Content-Type",Form.MIME);
                try(OutputStream stream=c.getOutputStream()){stream.write(bytes);}
            }
            int code=c.getResponseCode();
            if(code<200||code>=300)throw new Reject(code);
            try(InputStream stream=c.getInputStream();ByteArrayOutputStream buffer=new ByteArrayOutputStream()){
                byte[] chunk=new byte[4096];int n;
                while((n=stream.read(chunk))!=-1){
                    if(buffer.size()+n>262144)throw new IOException("response too large");
                    buffer.write(chunk,0,n);
                }
                String answer=new String(buffer.toByteArray(),StandardCharsets.UTF_8);
                if(path.endsWith("/export"))return Collections.singletonMap("csv",answer);
                return Form.parse(answer);
            }
        }catch(IOException ex){throw new UncheckedIOException(ex);}
        finally{if(c!=null)c.disconnect();}
    }

    private static byte[] decode(Map<String,String> t,String field){return Base64.getUrlDecoder().decode(t.get(field));}

    Result send(String sid,Map<String,String> grant){
        Reject.need(sid!=null&&sid.matches("[A-Z][A-Z0-9]{2,15}")&&sid.equals(grant.get("sid")),400);
        byte[] tid=decode(grant,"tid"),up=decode(grant,"up"),down=decode(grant,"down");
        byte[] rid=Wire.random(16);
        byte[] data=Wire.seal(up,tid,rid,0,0);
        cancelled=false;
        int sent=0;
        boolean alternate=grant.containsKey("budgetMs")&&grant.get("tid").equals(lastTicket);
        long deadline=alternate?admitStart+Long.parseLong(grant.get("budgetMs"))*1_000_000L:0;
        try{
            try(DatagramSocket sock=new DatagramSocket()){
                waiting=sock;
                sock.connect(InetAddress.getByName(host),udpPort);
                for(int baseMs:new int[]{1000,2000,4000}){
                    // Reserve a little time for /me and an optional HTTPS submission.
                    if(alternate&&deadline-System.nanoTime()<(baseMs+600)*1_000_000L)break;
                    if(Thread.currentThread().isInterrupted()||sock.isClosed())return new Result("CANCELLED",0,sent);
                    sock.send(new DatagramPacket(data,data.length));sent++;
                    long end=System.nanoTime()+(baseMs+ThreadLocalRandom.current().nextInt(101))*1000000L;
                    while(!sock.isClosed()&&System.nanoTime()<end){
                        long remaining=end-System.nanoTime();
                        sock.setSoTimeout((int)Math.max(1,(remaining+999999L)/1000000L));
                        DatagramPacket packet=new DatagramPacket(new byte[Wire.REPLY+1],Wire.REPLY+1);
                        try{sock.receive(packet);}catch(SocketTimeoutException timeout){break;}
                        if(packet.getLength()!=Wire.REPLY)continue;
                        Wire.Msg ack=Wire.open(down,Arrays.copyOf(packet.getData(),Wire.REPLY),2);
                        if(ack==null||!Arrays.equals(ack.tid,tid)||!Arrays.equals(ack.rid,rid))continue;
                        String[] names={"","RECORDED","ALREADY_RECORDED","CLOSED","TICKET_EXPIRED"};
                        return new Result(names[ack.status],ack.at,sent);
                    }
                    if(sock.isClosed())return new Result("CANCELLED",0,sent);
                }
            }catch(IOException e){
                if(cancelled)return new Result("CANCELLED",0,sent);
            }finally{waiting=null;}
            if(cancelled||Thread.currentThread().isInterrupted())return new Result("CANCELLED",0,sent);
            if(!alternate)return reconcile(sid,sent);
            return recover(sid,sent,deadline,data,down,tid,rid);
        }finally{Arrays.fill(up,(byte)0);Arrays.fill(down,(byte)0);}
    }
    private Result recover(String sid,int sent,long deadline,byte[] data,byte[] down,byte[] tid,byte[] rid){
        String path="/sessions/"+sid;
        try{
            Map<String,String> row=get(path+"/me");
            long at=Long.parseLong(row.get("at"));
            if(at>0)return new Result("FOUND_HTTPS",at,sent);
            if(!"OPEN".equals(row.get("state"))||deadline-System.nanoTime()<=0)
                return new Result("NEEDS_REVIEW",0,sent);
            if(cancelled||Thread.currentThread().isInterrupted())return new Result("CANCELLED",0,sent);
            // One copy of the original encrypted frame. A lost reply never authorizes a new request ID.
            try{
                Map<String,String> reply=post(path+"/deliver","frame",Base64.getUrlEncoder().withoutPadding().encodeToString(data));
                Wire.Msg ack=Wire.open(down,decode(reply,"ack"),2);
                if(ack!=null&&Arrays.equals(ack.tid,tid)&&Arrays.equals(ack.rid,rid)&&
                    (ack.status==Wire.RECORDED||ack.status==Wire.ALREADY_RECORDED)&&ack.at>0)
                    return new Result("HTTPS_DELIVERED",ack.at,sent);
            }catch(Reject e){if(e.code==401)return new Result("RELOGIN",0,sent);}
            catch(UncheckedIOException|IllegalArgumentException e){/* outcome unknown, re-read below */}
            return reconcile(sid,sent);
        }catch(UncheckedIOException e){return new Result("UNCERTAIN",0,sent);}
        catch(Reject e){if(e.code==401)return new Result("RELOGIN",0,sent);throw e;}
    }

    Result reconcile(String sid,int sent){
        try{
            Map<String,String> row=get("/sessions/"+sid+"/me");
            long at=Long.parseLong(row.get("at"));
            return new Result(at>0?"FOUND_HTTPS":"NEEDS_REVIEW",at,sent);
        }catch(UncheckedIOException e){return new Result("UNCERTAIN",0,sent);}
        catch(Reject e){if(e.code==401)return new Result("RELOGIN",0,sent);throw e;}
    }

    // A missing HTTPS response can arrive after the signed proof was already committed.
    // Read back this exact receipt. Do not issue another check-in or infer a verdict.
    Map<String,String> confirmUse(String sid,long receipt,Map<String,String> proof) {
        try {
            return post("/sessions/"+sid+"/confirm","nonce",proof.get("nonce"),"signature",proof.get("signature"));
        } catch (UncheckedIOException lost) {
            return reconcileUse(sid,receipt);
        }
    }

    Map<String,String> reconcileUse(String sid,long receipt) {
        try {
            Map<String,String> row=get("/sessions/"+sid+"/detail");
            if(receipt>0 && sid.equals(row.get("sid")) && Long.toString(receipt).equals(row.get("at"))
                    && row.get("decision")!=null)
                return Collections.singletonMap("decision",row.get("decision"));
        } catch (UncheckedIOException unavailable) {
            // The original confirmation may still be in flight. Show no success or absence.
        } catch (Reject denied) {
            if(denied.code==401)return Collections.singletonMap("decision","RELOGIN");
            throw denied;
        }
        return Collections.singletonMap("decision","UNCERTAIN");
    }

}
