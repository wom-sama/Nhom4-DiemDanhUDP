package ltm;

import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import static ltm.Check.*;
import static ltm.Federation.*;

/** Test driver only. The two synthetic sources of evidence are separate from the decision path. */
final class ClassFixture implements AutoCloseable {
    static final String GV="GV01",AREA="A301";
    record Phone(KeyPair login,KeyPair use,String cert){}
    record Seen(String cert,String area,long at){}
    final Time t=new Time();
    final Path dir=Files.createTempDirectory("g4-classroom-");
    final String secret=UUID.randomUUID().toString();
    final KeyPair issuer=key(),network=key();
    final Auth auth=new Auth(t);
    final Book book=Book.classroom(dir.resolve("db"),secret,auth,t);
    final Campus calendar=new Campus(auth,book,issuer.getPublic(),t);
    final Map<String,Seen> associations=new ConcurrentHashMap<>();
    final Map<String,String> tokens=new HashMap<>();
    final Map<String,Phone> phones=new HashMap<>();
    Classroom.Wifi source=(cert,challenge)->{
        Seen s=associations.get(cert);
        if(s==null)return null;
        return stamp(challenge,s,network.getPrivate());
    };
    final Classroom api=new Classroom(auth,book,calendar,t,network.getPublic(),(id,ch)->source.read(id,ch));
    ClassFixture(int n)throws Exception{
        api.coverage(AREA,Set.of(AREA));api.coverage("B204",Set.of("B204"));
        add(GV,true,"S5");
        for(int i=1;i<=n;i++)add("SV"+i,false,"S5");
    }
    static Classroom.Stamp stamp(String challenge,Seen seen,PrivateKey signer){
        return new Classroom.Stamp(seen.cert,seen.area,seen.at,
                sign(signer,Classroom.networkMessage(challenge,seen.cert,seen.area,seen.at)));
    }
    void add(String id,boolean teacher,String course)throws Exception{
        var phone=new Phone(key(),key(),enc(Wire.random(32)));
        phones.put(id,phone);
        auth.provision(id,teacher,course,phone.login.getPublic());
        login(id,phone.login,false);
        if(!teacher)api.bind(id,phone.login.getPublic(),phone.use.getPublic(),phone.cert);
    }
    void login(String id,KeyPair login,boolean move){
        var assertion=Federation.assertion(id,auth.challenge(id),move?"MOVE":"LOGIN",t.now+30_000,login,issuer.getPrivate());
        tokens.put(id,api.call("","POST","/campus/identity",assertion).get("token"));
    }
    Map<String,String> post(String id,String sid,String op,Map<String,String> f){
        return api.call(tokens.get(id),"POST","/sessions/"+sid+"/"+op,f);
    }
    Map<String,String> get(String id,String sid,String op){
        return api.call(tokens.get(id),"GET","/sessions/"+sid+(op.isBlank()?"":"/"+op),Map.of());
    }
    Map<String,String> teach(String sid,String op,Map<String,String> f){return post(GV,sid,op,f);}
    String version(String sid){return get(GV,sid,"exceptions").get("version");}
    String open(String sid,List<String> roster){
        api.schedule(sid,"HK1","S5",GV,t.now,600,AREA,roster);
        api.call(tokens.get(GV),"POST","/campus/"+sid+"/open",Map.of());
        return get(GV,sid,"project").get("qr");
    }
    void record(String id,String sid,String qr){
        var grant=post(id,sid,"admit",Map.of("qr",qr));
        var reply=recv(book,grant,packet(grant));
        if(reply.status!=Wire.RECORDED||reply.at!=t.now)throw new AssertionError("missing receipt");
    }
    void associate(String id,String area,long at){
        String cert=phones.get(id).cert;
        associations.put(cert,new Seen(cert,area,at));
    }
    Map<String,String> probe(String id,String sid){return post(id,sid,"probe",Map.of());}
    Map<String,String> signUse(String id,Map<String,String> challenge){
        return signUse(id,challenge,phones.get(id).use.getPrivate());
    }
    static Map<String,String> signUse(String id,Map<String,String> challenge,PrivateKey signer){
        return Map.of("nonce",challenge.get("nonce"),"signature",enc(sign(signer,Classroom.useMessage(id,challenge))));
    }
    String confirm(String id,String sid,Map<String,String> f){return post(id,sid,"confirm",f).get("decision");}
    void decide(String sid,String id,String action,String why){
        teach(sid,"review",Map.of("student",id,"decision",action,"reason",why,
            "seen",Set.of("DIRECT","MANUAL").contains(action)?"yes":"no","pin","","version",version(sid)));
    }
    void finish(String sid){
        if(!teach(sid,"finalize",Map.of("confirm",sid,"version",version(sid))).get("state").equals("FINAL"))
            throw new AssertionError("unsealed");
    }
    @Override public void close()throws Exception{
        book.close();Files.deleteIfExists(dir.resolve("db.mv.db"));Files.deleteIfExists(dir);
    }
}
