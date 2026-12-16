package ltm;

import android.app.Activity;
import android.os.*;
import android.hardware.biometrics.BiometricPrompt;
import android.hardware.biometrics.BiometricManager;
import android.security.keystore.*;
import android.view.Gravity;
import android.widget.TextView;
import android.widget.LinearLayout;
import android.graphics.Typeface;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.io.*;
import java.security.*;
import java.security.spec.ECGenParameterSpec;

/** Ephemeral API-30 instrumentation screen. Test-only. Never install on a personal phone. */
public class KeyActivity extends Activity {
    private static final String LOGIN="login",USE="attend",ID="SV01",SID="LTM04",S="/sessions/LTM04";
    private TextView view;
    private void line(LinearLayout list,String text,int size,int color,boolean bold,int top){
        TextView row=new TextView(this);
        row.setText(text);row.setTextColor(color);row.setTextSize(size);
        if(bold)row.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        row.setPadding(0,top,0,0);list.addView(row);
    }
    private void showReceipt(Client.Result r,String status){
        LinearLayout page=new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);page.setPadding(52,84,52,40);
        page.setBackgroundColor(0xfff5f8fe);
        line(page,"LẬP TRÌNH MẠNG     /     S5",14,0xff1261ae,true,0);
        line(page,SID+"     "+ID,26,0xff122857,true,38);
        line(page,status.equals("SUPPORTED")?"Đủ điều kiện":"Cần đối chiếu",27,0xff006651,true,70);
        java.text.SimpleDateFormat time=new java.text.SimpleDateFormat("HH:mm:ss.SSS",Locale.ROOT);
        time.setTimeZone(TimeZone.getTimeZone("Asia/Ho_Chi_Minh"));
        line(page,"Giờ server ghi nhận",15,0xff4a6282,false,36);
        line(page,time.format(new Date(r.at)),25,0xff122857,true,8);
        line(page,"UDP trên Android",17,0xff1261ae,true,76);
        line(page,"CHECKIN   "+Wire.REQUEST+" byte  →",17,0xff102454,false,18);
        line(page,"ACK             "+Wire.REPLY+" byte  ←",17,0xff102454,false,8);
        line(page,"Kết quả từ Java",17,0xff1261ae,true,46);
        line(page,r.status+"   /   "+status,15,0xff102454,true,20);
        line(page,"Chờ giảng viên chốt sổ",16,0xff4a6282,false,42);
        line(page,"Android Emulator, Wi-Fi mô phỏng",12,0xff4a6282,false,72);
        setContentView(page);
    }
    private KeyStore ks;
    private final CancellationSignal cancel=new CancellationSignal();
    private void write(String file,String s,boolean append)throws IOException{
        try(FileOutputStream out=openFileOutput(file,append?MODE_APPEND:MODE_PRIVATE)){
            out.write(s.getBytes(StandardCharsets.UTF_8));
        }
    }
    private synchronized void mark(String code){
        try{write("state",code+"\n",true);}catch(Exception e){throw new IllegalStateException(e);}
    }
    private void fail(Throwable e){
        mark("ERROR "+e.getClass().getSimpleName()+(e instanceof Reject?" "+((Reject)e).code:""));
        runOnUiThread(()->view.setText("Chưa thể xác nhận"));
    }
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        view=new TextView(this);view.setGravity(Gravity.CENTER);view.setTextSize(21);
        view.setTextColor(0xff112549);view.setBackgroundColor(0xfff6f9fd);
        view.setText("Lập trình mạng\nLTM04");setContentView(view);
        try{write("state","START\n",false);}catch(IOException e){throw new IllegalStateException(e);}
        final String phase=getIntent().getStringExtra("step");
        new Thread(()->{
            try{
                ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);
                if("setup".equals(phase))setup();
                else if("send".equals(phase))send();
                else if("changed".equals(phase)){
                    try{signature();mark("ERROR_KEY_STILL_USABLE");}
                    catch(KeyPermanentlyInvalidatedException e){mark("INVALIDATED");}
                    catch(java.security.UnrecoverableKeyException e){
                        if(e.getCause() instanceof KeyPermanentlyInvalidatedException)mark("INVALIDATED");
                        else throw e;
                    }
                }
            }catch(Throwable ex){fail(ex);}
        }).start();
    }
    @Override protected void onDestroy(){cancel.cancel();super.onDestroy();}
    private static String enc(byte[] bytes){return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);}
    private KeyPair make(String alias,boolean biometric)throws Exception{
        if(ks.containsAlias(alias))ks.deleteEntry(alias);
        KeyPairGenerator gen=KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC,"AndroidKeyStore");
        KeyGenParameterSpec.Builder spec=new KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1")).setDigests(KeyProperties.DIGEST_SHA256);
        if(biometric)spec.setUserAuthenticationRequired(true)
            .setUserAuthenticationParameters(0,KeyProperties.AUTH_BIOMETRIC_STRONG)
            .setInvalidatedByBiometricEnrollment(true);
        gen.initialize(spec.build());return gen.generateKeyPair();
    }
    private Signature signature()throws Exception{
        Signature s=Signature.getInstance("SHA256withECDSA");
        s.initSign((PrivateKey)ks.getKey(USE,null));return s;
    }
    private boolean refused()throws Exception{
        try{
            Signature s=signature();s.update(new byte[]{4,2});s.sign();return false;
        }catch(SignatureException|UserNotAuthenticatedException e){return true;}
    }
    private void setup()throws Exception{
        if(getSystemService(BiometricManager.class).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)!=
            BiometricManager.BIOMETRIC_SUCCESS)throw new IllegalStateException();
        KeyPair login=make(LOGIN,false),use=make(USE,true);
        if(login.getPrivate().getEncoded()==null&&use.getPrivate().getEncoded()==null)mark("PRIVATE_OPAQUE");
        if(!refused())throw new SecurityException();
        mark("NO_AUTH_REFUSED");
        write("keys",enc(login.getPublic().getEncoded())+"\n"+enc(use.getPublic().getEncoded()),false);
        mark("READY");
    }
    // The platform signs ECDSA in DER. Classroom uses fixed-width P1363 (32-byte r and s).
    // Only this operation's AndroidKeystore signature is converted, never data from the server.
    private static byte[] toRaw(byte[] der){
        if(der.length<8||der.length>72||der[0]!=48||der[1]!=der.length-2)throw new IllegalArgumentException();
        byte[] raw=new byte[64];int i=2;
        for(int j=0;j<2;j++){
            if(der[i++]!=2)throw new IllegalArgumentException();
            int len=der[i++]&255;
            if(len<1||len>33||i+len>der.length||der[i]<0)throw new IllegalArgumentException();
            if(len==33){if(der[i++]!=0)throw new IllegalArgumentException();len=32;}
            System.arraycopy(der,i,raw,32*(j+1)-len,len);i+=len;
        }
        if(i!=der.length)throw new IllegalArgumentException();
        return raw;
    }
    private void send()throws Exception{
        File f=new File(getFilesDir(),"config");
        String[] lines=new String(Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8).split("\n");
        if(!f.delete())throw new IOException("test config");
        Client c=new Client("10.0.2.2",Integer.parseInt(lines[2]),Integer.parseInt(lines[3]),Base64.getUrlDecoder().decode(lines[1]));
        c.login(ID,lines[0],(PrivateKey)ks.getKey(LOGIN,null));mark("LOGIN");
        Client.Result r=c.send(SID,c.post(S+"/admit","qr",lines[4]));
        if(r.at<=0)throw new IOException("receipt");
        mark("RECEIPT "+r.status+" "+r.sends);
        final Map<String,String> p=c.post(S+"/probe");
        if(!SID.equals(p.get("sid"))||r.at!=Long.parseLong(p.get("at")))throw new SecurityException();
        final Signature operation=signature();
        final byte[] body=String.join("\n","N4-CHECKIN-1",SID,ID,p.get("at"),p.get("nonce"),p.get("until")).getBytes(StandardCharsets.UTF_8);
        runOnUiThread(()->{
            view.setText("Lập trình mạng\nĐã nhận yêu cầu điểm danh");
            BiometricPrompt prompt=new BiometricPrompt.Builder(this)
               .setTitle("Xác nhận điểm danh").setSubtitle("Lập trình mạng  •  LTM04")
               .setDescription("Dùng vân tay để xác nhận lượt này.")
               .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
               .setNegativeButton("Để sau",getMainExecutor(),(d,which)->mark("CANCELLED")).build();
            prompt.authenticate(new BiometricPrompt.CryptoObject(operation),cancel,getMainExecutor(),
                new BiometricPrompt.AuthenticationCallback(){
                    @Override public void onAuthenticationFailed(){mark("MISMATCH");}
                    @Override public void onAuthenticationError(int code,CharSequence e){mark("ERROR_PROMPT_"+code);}
                    @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result){
                        mark("USER_VERIFIED_LOCALLY");
                        new Thread(()->{
                            try{
                                Signature sig=result.getCryptoObject().getSignature();sig.update(body);
                                String value=enc(toRaw(sig.sign()));
                                Map<String,String> answer=c.post(S+"/confirm","nonce",p.get("nonce"),"signature",value);
                                String decision=answer.get("decision");
                                mark(decision);
                                if(!refused())throw new SecurityException();
                                mark("SECOND_REFUSED");
                                runOnUiThread(()->showReceipt(r,decision));
                                mark("DONE");
                            }catch(Throwable e){fail(e);}
                        }).start();
                    }
                });
            mark("PROMPT");
        });
    }
}
