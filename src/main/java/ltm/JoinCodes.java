package ltm;

import java.security.SecureRandom;
import java.util.*;
import java.util.function.IntUnaryOperator;
import static ltm.Reject.need;

/**
 * One directory per Book, accessed only inside its monitor. A short code is a
 * locator, never an identity or a location claim. Students do not send a sid.
 */
final class JoinCodes {
    private record Display(String sid,String qr,String code,long start,long until){}
    private record First(String token,long until){}
    private final Map<String,First> first=new HashMap<>();
    private final boolean pair;
    private final Map<String,Display> byLesson=new HashMap<>();
    private final Map<String,Display> index=new HashMap<>();
    private final Map<String,Long> quarantine=new HashMap<>();
    private final IntUnaryOperator next;
    JoinCodes(){this(new SecureRandom()::nextInt);}
    JoinCodes(IntUnaryOperator next){this(next,false);}
    private JoinCodes(IntUnaryOperator next,boolean pair){this.next=next;this.pair=pair;}
    // Counter-experiment selected at startup, never a request parameter.
    static JoinCodes paired(){return new JoinCodes(new SecureRandom()::nextInt,true);}
    boolean requiresNext(String sid,String id,String token){
        if(!pair)return false;
        Display d=byLesson.get(sid);
        var key=sid+"/"+id;
        First seen=first.get(key);
        if(seen!=null&&seen.token.equals(token)&&seen.until==d.start){
            first.remove(key);
            return false;
        }
        first.put(key,new First(token,d.until));
        return true;
    }

    private String fresh(long now){
        quarantine.values().removeIf(time->time<=now);
        for(int i=0;i<64;i++){
            String code=String.format(Locale.ROOT,"%06d",next.applyAsInt(1_000_000));
            if(!quarantine.containsKey(code))return code;
        }
        throw new Reject(503);
    }
    Map<String,String> project(String sid,long start,long end,long now){
        Display d=byLesson.get(sid);
        if(d==null||now>=d.until){
            if(d!=null){index.remove(d.qr,d);index.remove(d.code,d);}
            String qr=Base64.getUrlEncoder().withoutPadding().encodeToString(Wire.random(16));
            need(!index.containsKey(qr),503);
            long interval=pair?3000:30_000;
            long from=now-(now-start)%interval;
            long until=Math.min(end,from+interval);
            if(pair)first.values().removeIf(seen->seen.until<from-interval);
            d=new Display(sid,qr,fresh(now),from,until);
            byLesson.put(sid,d);
            index.put(qr,d);
            index.put(d.code,d);
            quarantine.put(d.code,until+120_000);
        }
        return Map.of("sid",sid,"qr",d.qr,"code",d.code,"until",""+d.until);
    }
    String resolve(Map<String,String> input,long now){
        boolean qr=input.containsKey("qr");
        need(input.size()==1&&(qr||input.containsKey("code")),400);
        String key=input.get(qr?"qr":"code");
        Display d=index.get(key);
        need(d!=null&&now<d.until&&key.equals(qr?d.qr:d.code),403);
        return d.sid;
    }
}
