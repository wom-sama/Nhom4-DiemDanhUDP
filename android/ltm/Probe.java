package ltm;

import android.app.Instrumentation;
import android.os.Bundle;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.io.File;
import java.io.FileInputStream;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import java.util.*;

public final class Probe extends Instrumentation {
    private static final String ALIAS="group4-lab";
    private String phase;
    @Override public void onCreate(Bundle b){phase=b.getString("phase");start();}
    @Override public void onStart(){
        Bundle result=new Bundle();
        try{
            KeyStore store=KeyStore.getInstance("AndroidKeyStore");store.load(null);
            if("enroll".equals(phase)){
                if(!store.containsAlias(ALIAS)){
                    KeyPairGenerator g=KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC,"AndroidKeyStore");
                    g.initialize(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_SIGN)
                         .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                         .setDigests(KeyProperties.DIGEST_SHA256).build());
                    g.generateKeyPair();
                }
                getTargetContext().getFilesDir();
                result.putString("enrollment",Base64.getUrlEncoder().withoutPadding().encodeToString(
                      store.getCertificate(ALIAS).getPublicKey().getEncoded()));
            }else{
                Properties settings=new Properties();
                File file=new File(getTargetContext().getFilesDir(),"request");
                try(FileInputStream in=new FileInputStream(file)){settings.load(in);}
                finally{if(file.exists()&&!file.delete())throw new java.io.IOException("cannot remove test inputs");}
                String sid=settings.getProperty("sid"), path="/sessions/"+sid;
                Client client=new Client("10.0.2.2",Integer.parseInt(settings.getProperty("https")),
                     Integer.parseInt(settings.getProperty("udp")),Base64.getDecoder().decode(settings.getProperty("cert")));
                client.login("SV01",settings.getProperty("pass"),(PrivateKey)store.getKey(ALIAS,null));
                Map<String,String> grant=client.post(path+"/tickets","code",settings.getProperty("code"));
                long start=System.nanoTime();
                Client.Result answer=client.send(sid,grant);
                long ms=(System.nanoTime()-start)/1000000;
                String recorded=client.get(path+"/me").get("at");
                if(!recorded.equals(String.valueOf(answer.at)))throw new AssertionError("mismatched time");
                client.logout();
                result.putString("outcome",answer.status+","+answer.sends+","+ms+","+answer.at);
            }
            finish(-1,result);
        }catch(Throwable failure){
            StringBuilder why=new StringBuilder();
            for(Throwable e=failure;e!=null;e=e.getCause()){
                why.append(e.getClass().getSimpleName()).append('-');
                if(e instanceof Reject)why.append(((Reject)e).code);
                for(StackTraceElement item:e.getStackTrace())if(item.getClassName().startsWith("ltm.")){
                    why.append(item.getMethodName()).append(item.getLineNumber());break;
                }
            }
            result.putString("error",why.toString());finish(1,result);
        }
    }
}
