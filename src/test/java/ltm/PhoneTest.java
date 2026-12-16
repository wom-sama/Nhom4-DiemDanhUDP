package ltm;

import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.io.*;
import static ltm.Check.*;
import static ltm.Federation.*;

/** Host integration test for our isolated AVD only. One synthetic fingerprint (id 1) must be enrolled. */
public final class PhoneTest {
    static final String SERIAL="emulator-5592",AVD="N4CheckUse1216",PKG="vn.s5.classprobe",SID="LTM04",ID="SV01",GV="GV04";
    static String adb;
    static String guest(byte[] input,String... args)throws Exception{
        var command=new ArrayList<>(List.of(adb,"-s",SERIAL));command.addAll(List.of(args));
        var p=new ProcessBuilder(command).redirectErrorStream(true).start();
        try(var stream=p.getOutputStream()){stream.write(input);}
        if(!p.waitFor(15,TimeUnit.SECONDS)){
            p.destroyForcibly();throw new IOException("guest timeout");
        }
        String text=new String(p.getInputStream().readNBytes(4096),StandardCharsets.UTF_8).trim();
        if(p.exitValue()!=0)throw new IOException("guest exit "+p.exitValue()+" at "+args[0]);
        return text;
    }
    static String call(String... args)throws Exception{return guest(new byte[0],args);}
    static String read(String file)throws Exception{return call("exec-out","run-as",PKG,"cat","files/"+file);}
    static void screen(String file)throws Exception{
        var proc=new ProcessBuilder(adb,"-s",SERIAL,"exec-out","screencap","-p").redirectOutput(new File(file)).start();
        if(!proc.waitFor(4,TimeUnit.SECONDS)||proc.exitValue()!=0||Files.size(Path.of(file))<3000)
            throw new IOException("invalid test screenshot");
    }
    static String await(String expected,int seconds)throws Exception{
        long end=System.nanoTime()+seconds*1_000_000_000L;String state="";
        while(System.nanoTime()<end){
            state=read("state");
            if(state.contains(expected))return state;
            if(state.contains("ERROR"))throw new AssertionError(state);
            Thread.sleep(110);
        }
        throw new AssertionError("timeout waiting for "+expected+", result="+state);
    }
    static void begin(String phase)throws Exception{
        call("shell","am","force-stop",PKG);
        call("shell","am","start","-W","-n",PKG+"/ltm.KeyActivity","--es","step",phase);
    }
    static PublicKey publicKey(String encoded)throws Exception{
        return KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(dec(encoded)));
    }
    static void touch(int which)throws Exception{
        call("emu","finger","touch",""+which);call("emu","finger","remove");
    }
    public static void main(String[] args)throws Exception{
        adb=args[0];
        if(!call("emu","avd","name").lines().findFirst().orElse("").trim().equals(AVD))
            throw new IllegalStateException("wrong AVD");
        check("test APK installed on a disposable API 30 emulator",call("shell","pm","path",PKG).contains("base.apk")&&
                call("shell","getprop","ro.build.version.sdk").equals("30"));
        if(args[1].equals("changed")){
            begin("changed");
            check("Android invalidated the per-use key after another fingerprint was enrolled",
                await("INVALIDATED",12).contains("INVALIDATED"));
            System.out.println("PASS biometric-change "+count);return;
        }
        begin("setup");
        String state=await("READY",24);
        check("AndroidKeyStore returns distinct opaque keys",state.contains("PRIVATE_OPAQUE"));
        check("without prompt signing fails",state.contains("NO_AUTH_REFUSED"));
        var keys=read("keys").split("\n");
        PublicKey login=publicKey(keys[0]),use=publicKey(keys[1]);
        check("public keys are not interchangeable",!login.equals(use));
        var t=(java.util.function.LongSupplier)System::currentTimeMillis;
        var auth=new Auth(t);
        var gvKey=key();var network=key();var locator=key();var issuer=key();String cert=enc(Wire.random(32));
        String pass=UUID.randomUUID().toString(),passGV=UUID.randomUUID().toString();
        auth.enroll(ID,false,"S5",pass,login);auth.enroll(GV,true,"S5",passGV,gvKey.getPublic());
        var tmp=Files.createTempDirectory("g4-phone-");
        try(var book=Book.classroom(tmp.resolve("db"),UUID.randomUUID().toString(),auth,t)){
            var api=new Classroom(auth,book,new Campus(auth,book,issuer.getPublic(),t),t,network.getPublic(),locator.getPublic(),
                (expected,nonce)->{
                    long now=t.getAsLong();
                    return ClassFixture.located(nonce,new ClassFixture.Seen(cert,"AP01",now),network.getPrivate(),
                            locator.getPrivate(),ClassFixture.location("F3",600,500,100,now));
                });
            api.survey("A301",ClassFixture.floorPlan("F3"));
            api.coverage("AP01",Set.of("A301"));api.bind(ID,login,use,cert);
            try(var host=new Host(book,auth,tmp,api,4096,true)){
                var teacher=new Client("127.0.0.1",host.http(),host.port(),host.certificate());
                teacher.login(GV,passGV,gvKey.getPrivate());
                api.schedule(SID,"HK1","S5",GV,t.getAsLong(),300,"A301",List.of(ID));
                teacher.post("/campus/"+SID+"/open");
                var cg=teacher.get("/sessions/"+SID+"/project");
                String config=String.join("\n",pass,enc(host.certificate()),""+host.http(),""+host.port(),cg.get("qr"));
                guest(bytes(config),"shell","run-as "+PKG+" sh -c 'cat > files/config'");
                begin("send");
                String ready=await("PROMPT",20);
                check("Android client received server ACK before local confirmation",ready.contains("RECEIPT"));
                check("one UDP exchange from Android",host.stats().rx()>=1&&host.stats().replies()>=1);
                var received=teacher.get("/sessions/"+SID);
                check("ACK alone leaves a row unconfirmed",received.get("logged").equals("1")&&received.get("rows").contains("UNCHECKED"));
                Thread.sleep(700); // wait for the OS prompt transition before touching the synthetic sensor
                touch(7);
                check("unregistered synthetic finger rejected",await("MISMATCH",4).contains("MISMATCH")&&
                        teacher.get("/sessions/"+SID+"/exceptions").get("ids").equals(ID));
                boolean preexisting=args[1].equals("preexisting");
                touch(preexisting?2:1);
                String ok=await("DONE",8);
                check(preexisting?"another biometric enrolled before key creation is also accepted":
                     "signed with Android BiometricPrompt and accepted by Java",ok.contains("SUPPORTED"));
                check("second signing operation requires authentication again",ok.contains("SECOND_REFUSED"));
                var complete=teacher.get("/sessions/"+SID);
                check("one supported row and zero pending after confirmation",
                    complete.get("logged").equals("1")&&complete.get("rows").contains("SUPPORTED")&&
                    teacher.get("/sessions/"+SID+"/exceptions").get("ids").isEmpty());
                Thread.sleep(650); // capture only the test receipt, after the system prompt has gone
                screen(preexisting?"android-second.png":"android-receipt.png");
                teacher.post("/sessions/"+SID+"/close");
                teacher.post("/sessions/"+SID+"/finalize","version",teacher.get("/sessions/"+SID).get("version"),"confirm",SID);
                check("teacher finalized the one-row lesson",teacher.get("/sessions/"+SID).get("state").equals("FINAL"));
                Files.writeString(Path.of(preexisting?"phone-second-events.txt":"phone-events.txt"),ok+"\n");
            }
        }finally{
            Files.deleteIfExists(tmp.resolve("db.mv.db"));Files.deleteIfExists(tmp);
        }
        System.out.println("PASS Android + Java "+count);
    }
}
