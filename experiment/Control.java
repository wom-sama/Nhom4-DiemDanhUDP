package ltm;

import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;
import static ltm.Demo.ensure;

/**
 * Test fixture on a separate, ephemeral loopback port. The production Host is unchanged.
 * The only operation is to pass an existing authenticated frame to the same Book instance.
 */
final class Control implements AutoCloseable {
    private final HttpsServer server;
    private final ExecutorService pool=Executors.newFixedThreadPool(8);
    private final TrustManager[] trust;
    private final URL local;
    private static final String DATA_TYPE="application/octet-stream";

    Control(Book book,Path temp) throws Exception {
        String pwd=Base64.getUrlEncoder().withoutPadding().encodeToString(Wire.random(32));
        KeyStore keys=createLocalKey(temp,pwd);
        var km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(keys,pwd.toCharArray());
        var ctx=SSLContext.getInstance("TLSv1.3");
        ctx.init(km.getKeyManagers(),null,null);
        var known=KeyStore.getInstance("PKCS12");
        known.load(null,null);
        known.setCertificateEntry("control",keys.getCertificate("control"));
        var tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tm.init(known);
        trust=tm.getTrustManagers();
        server=HttpsServer.create(new InetSocketAddress("127.0.0.1",0),128);
        server.setHttpsConfigurator(new HttpsConfigurator(ctx){
            @Override public void configure(HttpsParameters p){
                var cfg=ctx.getDefaultSSLParameters();
                cfg.setProtocols(new String[]{"TLSv1.3"});
                p.setSSLParameters(cfg);
            }
        });
        server.createContext("/study",x->serve(x,book));
        server.setExecutor(pool);
        local=URI.create("https://127.0.0.1:"+server.getAddress().getPort()+"/study").toURL();
        server.start();
    }

    private static KeyStore createLocalKey(Path temp,String pwd) throws Exception {
        Path file=temp.resolve("control.p12");
        String exe=System.getProperty("os.name").startsWith("Windows")?"keytool.exe":"keytool";
        var b=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin",exe).toString(),
                "-genkeypair","-alias","control","-keyalg","EC","-groupname","secp256r1",
                "-dname","CN=LocalComparison","-validity","1","-ext","SAN=ip:127.0.0.1","-ext","EKU=serverAuth",
                "-storetype","PKCS12","-keystore",file.toString(),"-storepass:env","LOCAL_COMPARE_PW","-noprompt");
        b.environment().put("LOCAL_COMPARE_PW",pwd);
        b.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD);
        try {
            Process p=b.start();
            if(!p.waitFor(35,TimeUnit.SECONDS)){
                p.destroyForcibly();throw new IOException("keytool timeout");
            }
            if(p.exitValue()!=0)throw new IOException("failed to create temporary certificate");
            return KeyStore.getInstance(file.toFile(),pwd.toCharArray());
        } finally {Files.deleteIfExists(file);}
    }

    private static void serve(HttpExchange x,Book book) throws IOException {
        try(x){
            boolean correct=x.getRequestMethod().equals("POST") && x.getRequestURI().toString().equals("/study")
                    && DATA_TYPE.equals(x.getRequestHeaders().getFirst("Content-Type"));
            if(!correct){x.sendResponseHeaders(400,-1);return;}
            byte[] body=x.getRequestBody().readNBytes(Wire.REQUEST+1);
            byte[] answer=body.length==0?new byte[]{1}:book.udp(body);
            if(answer==null){x.sendResponseHeaders(400,-1);return;}
            x.getResponseHeaders().set("Cache-Control","no-store");
            x.getResponseHeaders().set("Content-Type",DATA_TYPE);
            x.getResponseHeaders().set("X-Study-Port",Integer.toString(x.getRemoteAddress().getPort()));
            x.sendResponseHeaders(200,answer.length);
            x.getResponseBody().write(answer);
        }
    }

    final class Link {
        private final SSLSocketFactory tls;
        private int firstPort=-1,postPort=-1;
        boolean reused(){return postPort>0 && firstPort==postPort;}
        Link() throws Exception {
            var ctx=SSLContext.getInstance("TLSv1.3");
            ctx.init(null,trust,null);
            tls=ctx.getSocketFactory();
        }
        void prime() throws IOException {
            firstPort=postPort=-1;
            ensure(Arrays.equals(post(new byte[0]),new byte[]{1}),"preheat failed");
        }
        byte[] post(byte[] data) throws IOException {
            HttpsURLConnection x=(HttpsURLConnection)local.openConnection(Proxy.NO_PROXY);
            x.setSSLSocketFactory(tls);
            x.setInstanceFollowRedirects(false);
            x.setUseCaches(false);
            x.setConnectTimeout(4000);x.setReadTimeout(8000);
            x.setRequestMethod("POST");
            x.setRequestProperty("Content-Type",DATA_TYPE);
            x.setFixedLengthStreamingMode(data.length);
            x.setDoOutput(true);
            try(var out=x.getOutputStream()){out.write(data);}
            ensure(x.getResponseCode()==200,"invalid reference reply");
            int port=x.getHeaderFieldInt("X-Study-Port",-1);
            ensure(port>0,"missing TCP connection stamp");
            if(data.length==0)firstPort=port; else postPort=port;
            try(var in=x.getInputStream()){
                byte[] reply=in.readNBytes(Wire.REPLY+1);
                ensure(data.length==0 || reused(),"TLS connection replaced after preheating");
                return reply;
            }
        }
    }
    @Override public void close() {
        server.stop(0);pool.shutdownNow();
    }
}
