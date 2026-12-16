package ltm;

import java.security.SecureRandom;
import java.util.*;
import static ltm.Reject.need;

/** Optional projection and admission mode. All methods run under the Book lock. */
final class Admission {
    private record Display(String qr,String code,long until){}
    private final SecureRandom random=new SecureRandom();
    private final Map<String,Display> displays=new HashMap<>();
    private final Map<String,Deque<Long>> errors=new HashMap<>();

    Map<String,String> project(String sid,long start,long deadline,long now){
        Display current=displays.get(sid);
        if(current==null||current.until<=now){
            String fresh;
            do{fresh=String.format(Locale.ROOT,"%04d",random.nextInt(10000));}
            while(current!=null&&fresh.equals(current.code));
            String qr="LTM4|"+sid+"|"+Base64.getUrlEncoder().withoutPadding().encodeToString(Wire.random(16));
            current=new Display(qr,fresh,Math.min(deadline,now+30_000-(now-start)%30_000));
            displays.put(sid,current);
        }
        return Map.of("sid",sid,"qr",current.qr,"code",current.code,"until",""+current.until);
    }
    private Deque<Long> errors(String key,long now,int limit){
        var q=errors.computeIfAbsent(key,k->new ArrayDeque<>());
        while(!q.isEmpty()&&q.peek()<=now-60_000)q.removeFirst();
        need(q.size()<limit,429);return q;
    }
    String validate(String sid,String user,Map<String,String> f,long now){
        Display d=displays.get(sid);
        need(d!=null&&now<d.until,403);
        if(f.keySet().equals(Set.of("qr"))){
            need(d.qr.equals(f.get("qr")),403);return "QR";
        }
        need(f.keySet().equals(Set.of("code")),400);
        var local=errors(sid+"/"+user,now,3);
        var total=errors(sid,now,15);
        if(!d.code.equals(f.get("code"))){
            local.addLast(now);total.addLast(now);throw new Reject(403);
        }
        return "CODE4";
    }
}
