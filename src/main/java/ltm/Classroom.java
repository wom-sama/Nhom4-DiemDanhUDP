package ltm;

import java.security.PublicKey;
import java.util.*;
import java.util.function.LongSupplier;
import java.util.concurrent.*;
import static ltm.Reject.need;
import static ltm.Federation.*;

/**
 * Two human roles. Book owns all durable state, Campus the schedule. The classroom
 * profile does not use the older room-witness or sampling endpoints.
 * This lab verifies signatures. It does NOT implement biometrics, Android hardware
 * attestation, Wi-Fi authentication, RF positioning or the university directory.
 */
final class Classroom implements Host.Api {
    record Stamp(String cert,String area,long observed,byte[] signature,String fix,byte[] fixSignature){}
    interface Wifi {
        // Server-side adapter. Only the test driver supplies observations in this lab.
        Stamp read(String expectedCertificate,String nonce);
    }
    private record Binding(PublicKey login,PublicKey use,String cert){}
    private record Probe(String token,Binding binding,Book.Window window,long expires,Map<String,String> fields){}
    private final Map<String,Binding> bindings=new HashMap<>();
    private final Set<PublicKey> keys=new HashSet<>();
    private final Set<String> certs=new HashSet<>();
    private final Map<String,String> zones=new HashMap<>();
    private final Map<String,Set<String>> coverage=new ConcurrentHashMap<>();
    private final Semaphore lookups=new Semaphore(8);
    private final Map<String,Probe> pending=new HashMap<>();
    // Optional lab profile, configured before opening sessions. All times are server times.
    private final Map<String,Long> notBefore=new HashMap<>();
    private volatile int spacing;
    private long nextProbe;
    void pace(int intervalMs){
        if(intervalMs<1||intervalMs>100)throw new IllegalArgumentException("spacing");
        synchronized(book){spacing=intervalMs;}
    }
    private Map<String,String> pacedAdmit(String token,String method,String path,Map<String,String> f,String sid){
        synchronized(book){
            var user=auth.require(token);
            long now=clock.getAsLong();
            String key=sid+"/"+user.id();
            long slot=notBefore.getOrDefault(key,Math.max(now,nextProbe));
            // Do not promise a slot after the lab's automatic verification window.
            need(slot-now<=80_000,503);
            var out=new HashMap<>(calendar.call(token,method,path,f));
            if(!notBefore.containsKey(key))nextProbe=slot+spacing;
            notBefore.put(key,slot);
            out.put("probeAfterMs",Long.toString(Math.max(0,slot-now)));
            return Map.copyOf(out);
        }
    }
    private final Auth auth;
    private final Book book;
    private final Campus calendar;
    private final LongSupplier clock;
    private final PublicKey network,locator;
    private final Map<String,WifiZone> plans=new ConcurrentHashMap<>();
    void survey(String zone,WifiZone plan){
        need(plans.putIfAbsent(zone,plan)==null,409);
    }
    private final Wifi wifi;
    private long sweep;
    Classroom(Auth auth,Book book,Campus calendar,LongSupplier clock,PublicKey network,PublicKey locator,Wifi wifi){
        if(book.online()){
            if(network!=null||locator!=null||wifi!=null)throw new IllegalArgumentException("Unexpected observation source");
        }else if(network.equals(Objects.requireNonNull(locator)))throw new IllegalArgumentException("Separate signers required");
        this.locator=locator;
        this.auth=auth;this.book=book;this.calendar=calendar;this.clock=clock;this.network=network;this.wifi=wifi;
    }
    static Classroom online(Auth auth,Book book,Campus calendar,LongSupplier clock){
        need(book.online(),409);
        return new Classroom(auth,book,calendar,clock,null,null,null);
    }
    void bindDevice(String id,PublicKey login,PublicKey use){
        need(book.online(),409);
        bind(id,login,use,null);
    }
    // The lab provisions bindings out of band. Never accept an enrollment from a check-in request.
    void bind(String id,PublicKey login,PublicKey use,String cert){
        synchronized(book){
            need(!bindings.containsKey(id),409);
            associate(id,login,use,cert);
        }
    }
    // Fixture-only operation after a trusted MOVE. There is no HTTP route for this.
    void rebind(String token,PublicKey use,String cert){
        synchronized(book){
            var user=auth.require(token);
            PublicKey login=auth.device(token);
            var old=bindings.get(user.id());
            need(!user.teacher()&&old!=null&&!login.equals(old.login),409);
            associate(user.id(),login,use,cert);
            pending.keySet().removeIf(k->k.endsWith("/"+user.id()));
        }
    }
    private void associate(String id,PublicKey login,PublicKey use,String cert){
            need(id.matches("[A-Za-z][A-Za-z0-9.]{1,23}")&&(book.online()?cert==null:cert!=null&&cert.matches("[A-Za-z0-9_-]{43}"))&&
                !login.equals(use)&&login.getAlgorithm().equals("EC")&&use.getAlgorithm().equals("EC"),400);
            need(!keys.contains(login)&&!keys.contains(use)&&(cert==null||!certs.contains(cert)),409);
            bindings.put(id,new Binding(login,use,cert));keys.add(login);keys.add(use);if(cert!=null)certs.add(cert);
    }
    // A signed observation names an AP group. Only an unambiguous, pre-mapped group is eligible.
    void coverage(String ap,Set<String> rooms){
        need(ap.matches("[A-Z0-9]{1,20}")&&!rooms.isEmpty()&&rooms.stream().allMatch(x->x.matches("[A-Z0-9]{1,20}")),400);
        need(coverage.putIfAbsent(ap,Set.copyOf(rooms))==null,409);
    }
    private Stamp lookup(String cert,String nonce){
        if(!lookups.tryAcquire())return null;
        var work=new FutureTask<Stamp>(()->wifi.read(cert,nonce));
        Thread.startVirtualThread(()->{try{work.run();}finally{lookups.release();}});
        try{return work.get(800,TimeUnit.MILLISECONDS);}
        catch(TimeoutException|ExecutionException ex){return null;}
        catch(InterruptedException ex){Thread.currentThread().interrupt();return null;}
        finally{work.cancel(true);}
    }
    void schedule(String sid,String term,String course,String owner,long start,int seconds,String area,List<String> ids){
        synchronized(book){
            calendar.slot(sid,term,course,owner,start,seconds,area,ids);
            zones.put(sid,area);
        }
    }
    static byte[] useMessage(String id,Map<String,String> p){
        return bytes(String.join("\n","N4-CHECKIN-1",p.get("sid"),id,p.get("at"),p.get("nonce"),p.get("until")));
    }
    static byte[] networkMessage(String nonce,String cert,String area,long seen){
        return bytes(String.join("\n","N4-NET-1",nonce,cert,area,Long.toString(seen)));
    }
    private void current(String token,String key,Probe p,String nonce){
        need(p!=null&&p==pending.get(key)&&p.token.equals(token)&&nonce.equals(p.fields.get("nonce"))&&
                clock.getAsLong()<p.expires&&p.binding.login.equals(auth.device(token)),403);
    }
    private Map<String,String> prove(String token,String sid,String op,Map<String,String> f){
        final String id,key,zone;
        final Probe p;
        synchronized(book){
            var u=auth.require(token);
            need(!u.teacher(),403);id=u.id();key=sid+"/"+id;
            zone=zones.get(sid);need(zone!=null,404);
            long now=clock.getAsLong();
            if(now>=sweep){sweep=now+1000;pending.values().removeIf(v->v.expires<=now);notBefore.values().removeIf(v->v<=now);}
            if(op.equals("probe")){
                need(f.isEmpty(),400);
                var window=book.eligible(token,sid);
                need(now>=notBefore.getOrDefault(key,0L),429);
                var binding=bindings.get(id);
                need(binding!=null&&binding.login.equals(auth.device(token)),403);
                var existing=pending.get(key);
                if(existing!=null&&existing.token.equals(token)&&existing.window.equals(window)
                        &&existing.expires>now)return existing.fields;
                long expires=Math.min(now+15_000,window.end());
                var data=Map.of("sid",sid,"at",""+window.recorded(),"until",""+expires,"nonce",enc(Wire.random(32)));
                pending.put(key,new Probe(token,binding,window,expires,data));
                return data;
            }
            need(f.keySet().equals(Set.of("nonce","signature"))&&f.get("signature").length()<=100,400);
            p=pending.get(key);current(token,key,p,f.get("nonce"));
        }
        // Neither ECDSA verification nor the observation lookup holds the transaction lock.
        need(verify(p.binding.use,useMessage(id,p.fields),dec(f.get("signature"))),403);
        var nonce=p.fields.get("nonce");
        if(book.online()){
            synchronized(book){
                current(token,key,p,nonce);
                String decision=book.confirmSigned(token,sid,p.window,p.expires);
                pending.remove(key);
                return Map.of("decision",decision);
            }
        }
        Stamp s=lookup(p.binding.cert,nonce);
        long now=clock.getAsLong();
        boolean trusted=s!=null&&p.binding.cert.equals(s.cert)&&s.area!=null
                &&s.observed>=p.window.recorded()&&s.observed<=now&&now-s.observed<=5_000
                &&s.signature!=null&&verify(network,networkMessage(nonce,s.cert,s.area,s.observed),s.signature);
        WifiZone plan=plans.get(zone);
        var fix=trusted&&plan!=null?plan.read(s,locator,nonce,p.window.recorded(),now):null;
        synchronized(book){
            current(token,key,p,nonce);
            Set<String> rooms=trusted?coverage.get(s.area):null;
            if(!Set.of(zone).equals(rooms)){
                // Only a fresh statement from the trusted source for ONE other room conflicts.
                boolean conflict=rooms!=null&&rooms.size()==1&&!rooms.contains(zone);
                if(conflict)book.outside(token,sid,p.window,p.expires,s.observed);
                need(book.eligible(token,sid).equals(p.window),409);
                return Map.of("decision","WAIT_NETWORK","action",conflict?"REVIEW":"WAIT_SOURCE");
            }
            if(fix==null || fix.match()==WifiZone.Match.BORDER){
                need(book.eligible(token,sid).equals(p.window),409);
                return Map.of("decision","WAIT_NETWORK","action",fix!=null&&fix.fitsSomewhere()?"REMEASURE":"WAIT_SOURCE");
            }
            // Recheck freshness inside the database operation, even after waiting for its lock.
            String decision=book.resolveLocation(token,sid,p.window,p.expires,s.observed,fix);
            pending.remove(key);
            return Map.of("decision",decision);
        }
    }
    @Override public Map<String,String> call(String token,String method,String path,Map<String,String> f){
        var parts=path.split("/",-1);
        if(parts.length==4&&parts[1].equals("campus")){
            if(Set.of("nonce","presence").contains(parts[3]))throw new Reject(404);
            if(parts[3].equals("open")){
                need(f.isEmpty(),400);
                return calendar.call(token,method,path,Map.of("mode","CLASS"));
            }
        }
        if(spacing>0&&parts.length==4&&parts[1].equals("sessions")&&parts[3].equals("admit"))
            return pacedAdmit(token,method,path,f,parts[2]);
        if(parts.length==4&&parts[1].equals("sessions")&&Set.of("probe","confirm").contains(parts[3])){
            need(method.equals("POST"),405);
            return prove(token,parts[2],parts[3],f);
        }
        return calendar.call(token,method,path,f);
    }
}
