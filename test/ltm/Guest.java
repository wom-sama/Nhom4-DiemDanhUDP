package ltm;

import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

/** Instrumentation harness for our own isolated, disposable AVD. Never select a default device. */
public final class Guest {
    static String adb;
    static final String SERIAL="emulator-5580";
    static String run(byte[] input,String... args)throws Exception{
        var command=new ArrayList<>(List.of(adb,"-s",SERIAL));command.addAll(Arrays.asList(args));
        var p=new ProcessBuilder(command).redirectErrorStream(true).start();
        try(OutputStream out=p.getOutputStream()){out.write(input);}
        if(!p.waitFor(50,TimeUnit.SECONDS)){
            p.destroyForcibly();throw new IOException("instrumentation timeout");
        }
        String result=new String(p.getInputStream().readNBytes(4096),StandardCharsets.UTF_8);
        if(p.exitValue()!=0)throw new IOException("adb exit "+p.exitValue()+" ("+args[0]+")");
        return result;
    }
    static String phase(String phase,String field)throws Exception{
        String log=run(new byte[0],"shell","am","instrument","-w","-e","phase",phase,"vn.s5.ltmprobe/ltm.Probe");
        Matcher match=Pattern.compile("INSTRUMENTATION_RESULT: "+field+"=([^\\r\\n]+)").matcher(log);
        if(!match.find()||!log.contains("INSTRUMENTATION_CODE: -1")){
            var why=Pattern.compile("INSTRUMENTATION_RESULT: error=([^\\r\\n]+)").matcher(log);
            throw new AssertionError(why.find()?why.group(1):"guest not ready");
        }
        return match.group(1).trim();
    }
    public static void main(String[] args)throws Exception{
        adb=args[0];
        if(!run(new byte[0],"emu","avd","name").trim().startsWith("G4Lab\r") &&
           !run(new byte[0],"emu","avd","name").lines().findFirst().orElse("").trim().equals("G4Lab"))
            throw new IllegalStateException("Use disposable G4Lab only");
        String enrolled=phase("enroll","enrollment");
        PublicKey phone=KeyFactory.getInstance("EC").generatePublic(
                new X509EncodedKeySpec(Base64.getUrlDecoder().decode(enrolled)));
        var keys=Check.key();
        var auth=new Auth(System::currentTimeMillis);
        String pass=UUID.randomUUID().toString(),tg=UUID.randomUUID().toString();
        auth.enroll("SV01",false,"S5",pass,phone);auth.enroll("gv5",true,"S5",tg,keys.getPublic());
        Path tmp=Files.createTempDirectory("ltm-android-");
        List<String> log=new ArrayList<>(List.of("sid,network,outcome,sends,elapsed_ms,server_epoch_ms,rows"));
        try(var book=new Book(tmp.resolve("state"),UUID.randomUUID().toString(),auth,System::currentTimeMillis);
            var host=new Host(book,auth,tmp)){
            var gv=new Client("127.0.0.1",host.http(),host.port(),host.certificate());
            gv.login("gv5",tg,keys.getPrivate());
            String[] want={"RECORDED","ALREADY_RECORDED","RECORDED","FOUND_HTTPS","NEEDS_REVIEW",
                           "RECORDED","ALREADY_RECORDED","RECORDED"};
            int[] sends={1,2,2,3,3,1,2,2};
            for(var type:Relay.Case.values()){
                int i=type.ordinal();
                String sid="MOB"+i,s="/sessions/"+sid;
                gv.post("/sessions","sid",sid,"students","SV01","mode","FULL","seconds","600");
                try(var relay=new Relay(host,type)){
                    Properties cfg=new Properties();
                    cfg.setProperty("sid",sid);cfg.setProperty("pass",pass);
                    cfg.setProperty("code",gv.get(s+"/code").get("code"));
                    cfg.setProperty("cert",Base64.getEncoder().encodeToString(host.certificate()));
                    cfg.setProperty("https",Integer.toString(host.http()));cfg.setProperty("udp",Integer.toString(relay.port()));
                    ByteArrayOutputStream buf=new ByteArrayOutputStream();cfg.store(buf,null);
                    run(buf.toByteArray(),"shell","-T","run-as","vn.s5.ltmprobe","dd","of=files/request");
                    String outcome=phase("test","outcome");
                    var got=outcome.split(",");
                    String logged=gv.get(s).get("logged");
                    if(!got[0].equals(want[i])||!got[1].equals(""+sends[i])||!relay.sameBytes||
                          !logged.equals(type==Relay.Case.NO_UDP?"0":"1")||relay.requests!=sends[i])
                        throw new AssertionError(type+" "+outcome+" "+logged);
                    String line=sid+","+type+","+outcome+","+logged;
                    System.out.println(line);log.add(line);gv.post(s+"/close");
                }
            }
            gv.logout();
            Files.write(Path.of("evidence",args.length>1&&args[1].equals("edge")?"android-edge.csv":"android.csv"),log,StandardCharsets.UTF_8);
            System.out.println("PASS Android "+(log.size()-1));
        }finally{
            try(var files=Files.list(tmp)){for(Path f:files.toList())Files.delete(f);}
            Files.delete(tmp);
        }
    }
}
