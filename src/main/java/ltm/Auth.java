package ltm;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.function.LongSupplier;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import static ltm.Reject.need;

/** The laboratory roster is provisioned outside HTTP. A caller cannot enroll itself or select a role. */
final class Auth {
    record User(String id,boolean teacher,String course){}
    private record Account(User user,byte[] salt,byte[] verifier,PublicKey key){}
    private record Session(User user,long expiry){}
    private record Nonce(String value,long expiry){}
    private final Map<String,Set<String>> enrolled=new HashMap<>();
    private final Map<String,Account> accounts=new HashMap<>();
    private final Map<String,Session> sessions=new HashMap<>();
    private final Map<String,String> current=new HashMap<>();
    private final Set<PublicKey> devices=new HashSet<>();
    private final Map<String,Deque<Nonce>> challenges=new HashMap<>();
    private final Map<String,Deque<Long>> attempts=new HashMap<>();
    private final LongSupplier time;

    Auth(LongSupplier time){this.time=time;}
    private static String random(){return Base64.getUrlEncoder().withoutPadding().encodeToString(Wire.random(32));}

    private static byte[] derive(String password,byte[] salt){
        PBEKeySpec spec=new PBEKeySpec(password.toCharArray(),salt,600_000,256);
        try{return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();}
        catch(GeneralSecurityException e){throw new IllegalStateException(e);}
        finally{spec.clearPassword();}
    }

    void enroll(String id,boolean teacher,String course,String password,PublicKey pk){
        need(id.matches("[A-Za-z][a-zA-Z0-9.]{1,23}") && password.length()>=16 && password.length()<=128
            && course.matches("[A-Z][A-Z0-9]{1,12}") && pk.getAlgorithm().equals("EC"),400);
        byte[] salt=Wire.random(16);
        var acc=new Account(new User(id,teacher,course),salt,derive(password,salt),pk);
        register(acc);
    }
    /** Federated directory entries have no local verifier. This is not an HTTP enrollment route. */
    void provision(String id,boolean teacher,String course,PublicKey pk){
        need(id.matches("[A-Za-z][a-zA-Z0-9.]{1,23}")&&course.matches("[A-Z][A-Z0-9]{1,12}")
                &&pk.getAlgorithm().equals("EC"),400);
        register(new Account(new User(id,teacher,course),null,null,pk));
    }
    private synchronized void register(Account a){
        need(!accounts.containsKey(a.user.id)&&devices.add(a.key),409);
        accounts.put(a.user.id,a);
    }
    // Additional courses come only from a pre-checked directory outside HTTP.
    synchronized void assign(String id,String course){
        need(accounts.containsKey(id)&&course.matches("[A-Z][A-Z0-9]{1,12}"),400);
        enrolled.computeIfAbsent(id,k->new HashSet<>()).add(course);
    }
    synchronized boolean assigned(User u,String course){
        return u.course.equals(course)||enrolled.getOrDefault(u.id,Set.of()).contains(course);
    }
    synchronized boolean studentIn(String id,String course){
        Account a=accounts.get(id);
        return a!=null&&!a.user.teacher()&&assigned(a.user,course);
    }

    synchronized String challenge(String id){
        String nonce=random();
        if(accounts.containsKey(id)){
            long now=time.getAsLong();
            var pending=challenges.computeIfAbsent(id,x->new ArrayDeque<>());
            while(!pending.isEmpty()&&(pending.peek().expiry<=now||pending.size()>=4))pending.remove();
            pending.add(new Nonce(nonce,now+60_000));
        }
        return nonce;
    }
    private static boolean valid(Account a,String id,String nonce,String signed){
        try {
            Signature v=Signature.getInstance("SHA256withECDSA");
            v.initVerify(a.key);
            v.update(("LTM2\n"+id+"\n"+nonce).getBytes(StandardCharsets.UTF_8));
            return v.verify(Base64.getUrlDecoder().decode(signed));
        }catch(GeneralSecurityException|IllegalArgumentException e){return false;}
    }
    String login(String id,String password,String nonce,String signed){
        Account a;
        synchronized(this){
            long now=time.getAsLong();
            a=accounts.get(id);
            var q=attempts.computeIfAbsent(a==null?"?":id,k->new ArrayDeque<>());
            while(!q.isEmpty()&&q.peek()<=now-60_000)q.remove();
            need(q.size()<5,429); q.add(now);
            var pending=challenges.get(id);
            need(a!=null && pending!=null && signed.length()<=128 && password.length()<=128
                && pending.removeIf(item->item.value.equals(nonce)&&item.expiry>now),401);
        }
        // Expensive derivation must not block the UDP writer.
        need(a.verifier!=null && valid(a,id,nonce,signed) && MessageDigest.isEqual(derive(password,a.salt),a.verifier),401);
        synchronized(this){
            need(accounts.get(id)==a,401); // re-check after PBKDF2 in case a key was retired
            return issue(a);
        }
    }
    private String issue(Account a){
        String id=a.user.id,token=random();
        String old=current.put(id,token);
        if(old!=null)sessions.remove(old);
        sessions.put(token,new Session(a.user,time.getAsLong()+900_000));
        attempts.remove(id);
        challenges.remove(id);
        return token;
    }
    synchronized PublicKey device(String token){return accounts.get(require(token).id()).key;}
    // Only the trusted adapter may call this after checking issuer and holder signatures.
    synchronized String federated(String id,String nonce,PublicKey pk,boolean replace,Runnable invalidate){
        Account a=accounts.get(id);
        var queue=challenges.get(id);
        long now=time.getAsLong();
        need(a!=null&&queue!=null&&queue.stream().anyMatch(n->n.expiry>now&&n.value.equals(nonce)),401);
        if(replace){
            need(!devices.contains(pk),409);
            invalidate.run();
            devices.remove(a.key);devices.add(pk);
            a=new Account(a.user,a.salt,a.verifier,pk);
            accounts.put(id,a);
        }else need(a.key.equals(pk),403);
        return issue(a);
    }
    synchronized boolean active(String token){
        Session s=sessions.get(token);return s!=null && s.expiry>time.getAsLong();
    }
    synchronized User require(String token){
        Session s=sessions.get(token);
        if(s==null||s.expiry<=time.getAsLong()){sessions.remove(token);throw new Reject(401);}
        return s.user;
    }
    synchronized void logout(String token){var u=require(token);sessions.remove(token);current.remove(u.id,token);}
}
