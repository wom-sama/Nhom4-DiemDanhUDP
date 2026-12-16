package ltm;

import java.security.*;
import java.text.Normalizer;
import java.util.*;
import java.util.function.LongSupplier;
import static ltm.Reject.need;
import static ltm.Federation.*;

/** Opt-in HTTPS adapter. The lab injects read-only teaching assignments and approved changes. */
final class Campus implements Host.Api{
    private record Subject(String name,String section){}
    private record Slot(String sid,String term,String course,String owner,long start,int seconds,
                        String room,PublicKey witness,List<String> initial){}
    private record Challenge(String token,String nonce,long until){}
    private final Map<String,Subject> directory=new HashMap<>();
    private final Map<String,Slot> calendar=new TreeMap<>();
    private final Map<String,List<String>> latest=new HashMap<>();
    private final Map<String,Challenge> challenges=new HashMap<>();
    private final Map<String,PublicKey> readers=new HashMap<>();
    private final Auth auth;
    private final Book book;
    private final LongSupplier clock;
    private final Federation identity;
    Campus(Auth auth,Book book,PublicKey issuer,LongSupplier time){
        this.auth=auth;this.book=book;clock=time;
        identity=new Federation(auth,book,issuer,time);
    }
    // Installed by the fixture, never by a request.
    void person(String id,String name,String section){directory.put(id,new Subject(name,section));}
    void slot(String sid,String term,String course,String owner,long start,int seconds,String room,PublicKey pk,List<String> ids){
        need(sid.matches("[A-Z][A-Z0-9]{2,15}")&&term.matches("[A-Z0-9]{2,16}")&&room.matches("[A-Z0-9]{1,20}")
             &&!calendar.containsKey(sid)&&seconds>=30&&seconds<=7200&&new HashSet<>(ids).size()==ids.size(),400);
        calendar.put(sid,new Slot(sid,term,course,owner,start,seconds,room,pk,List.copyOf(ids)));
        latest.put(sid,List.copyOf(ids));
    }
    // Trusted classroom configuration, never selected by a phone.
    void requireCard(String sid,PublicKey verificationKey){
        need(calendar.containsKey(sid)&&readers.putIfAbsent(sid,verificationKey)==null,409);
    }
    void refresh(String sid,List<String> ids){
        synchronized(book){
            var s=calendar.get(sid);
            need(s!=null&&ids.size()<=150&&new HashSet<>(ids).size()==ids.size(),400);
            for(String id:ids)need(auth.studentIn(id,s.course),403);
            latest.put(sid,List.copyOf(ids));
        }
    }
    private static void require(String got,String desired,Map<String,String> f,String... keys){
        need(got.equals(desired),405);need(f.keySet().equals(Set.of(keys)),400);
    }
    private static String normalize(String s){
        return Normalizer.normalize(s.toLowerCase(Locale.ROOT),Normalizer.Form.NFD)
            .replaceAll("\\p{M}","").replace('đ','d').trim();
    }
    private static Set<String> ids(Map<String,String> b){
        Set<String> rows=new TreeSet<>();
        for(String row:b.get("rows").split("\r\n"))if(!row.startsWith("sid,"))rows.add(row.split(",",3)[1]);
        return rows;
    }
    private Map<String,String> diff(String token,Slot s){
        var b=book.handle(token,"GET","/sessions/"+s.sid,Map.of());
        var current=ids(b);var add=new TreeSet<>(latest.get(s.sid));
        add.removeAll(current);current.removeAll(latest.get(s.sid));
        String a=String.join(",",add),d=String.join(",",current),version=b.get("version");
        try{
            String digest=enc(MessageDigest.getInstance("SHA-256").digest(bytes(String.join("\n",s.sid,version,a,d))));
            return Map.of("version",version,"add",a,"remove",d,"digest",digest);
        }catch(NoSuchAlgorithmException ex){throw new IllegalStateException(ex);}
    }
    private boolean visible(Slot s,Auth.User u,Map<String,Boolean> memberships){
        if(!u.course().equals(s.course))return false;
        if(u.teacher())return s.owner.equals(u.id());
        Boolean approved=memberships.get(s.sid);
        return approved!=null?approved:s.initial.contains(u.id())||latest.get(s.sid).contains(u.id());
    }
    private Map<String,String> lists(String token,Auth.User u,String op,String method,Map<String,String> f){
        boolean post=op.equals("history")||op.equals("schedule");
        if(post)require(method,"POST",f,"term");else require(method,"GET",f);
        var terms=new TreeSet<String>();var rows=new StringJoiner("\n");int total=0,absent=0;
        Map<String,Boolean> memberships=u.teacher()?Map.of():book.memberships(token);
        for(var s:calendar.values()){
            if(!visible(s,u,memberships))continue;
            if(op.equals("terms")){terms.add(s.term);continue;}
            if(post&&!s.term.equals(f.get("term")))continue;
            if(op.equals("schedule")){
                rows.add(s.sid+"|"+s.term+"|"+s.start+"|"+s.room);continue;
            }
            Map<String,String> d;
            try{d=book.handle(token,"GET","/sessions/"+s.sid+(u.teacher()?"/summary":"/detail"),Map.of());}
            catch(Reject e){if(e.code==404||e.code==403)continue;throw e;}
            if(op.equals("home")){
                if(d.get("state").equals("OPEN")){rows.add(s.sid);total++;}
            }else if(d.get("state").equals("FINAL")){
                total++;
                if(u.teacher())rows.add(s.sid+"|"+s.start+"|"+d.get("received")+"|"+d.get("present")+"|"
                    +d.get("supported")+"|"+d.get("absent")+"|"+d.get("pending")+"|"+d.get("version"));
                else{
                    if(d.get("decision").equals("ABSENT"))absent++;
                    rows.add(String.join("|",s.sid,""+s.start,d.get("entry"),d.get("via"),d.get("at"),
                            d.get("decision"),d.get("judged")));
                }
            }
        }
        return switch(op){
            case "terms" -> Map.of("terms",String.join(",",terms));
            case "schedule" -> Map.of("slots",rows.toString());
            case "home" -> Map.of("slots",rows.toString(),"action",total==0?"EMPTY":total==1?"OPEN":"CHOOSE");
            default -> u.teacher()?Map.of("rows",rows.toString(),"total",""+total):
                    Map.of("rows",rows.toString(),"total",""+total,"absent",""+absent);
        };
    }
    private Map<String,String> evidence(String token,String sid,String op,String method,Map<String,String> f){
        final String key;
        final PublicKey reader,device;
        final Challenge ch;
        final Auth.User u;
        final Slot s;
        synchronized(book){
            u=auth.require(token);need(!u.teacher(),403);
            s=calendar.get(sid);need(s!=null,404);
            key=s.sid+"/"+u.id();
            long now=clock.getAsLong();
            if(op.equals("nonce")){
                require(method,"POST",f);
                var d=book.handle(token,"GET","/sessions/"+s.sid+"/detail",Map.of());
                need(d.get("mode").equals("ASSISTED")&&d.get("state").equals("OPEN")&&d.get("room").equals("0"),409);
                String nonce=enc(Wire.random(32));
                long until=Math.min(now+15_000,s.start+s.seconds*1000L);
                challenges.put(key,new Challenge(token,nonce,until));
                return Map.of("nonce",nonce,"room",s.room,"until",""+until);
            }
            reader=readers.get(s.sid);
            if(reader!=null)require(method,"POST",f,"nonce","signature","roomSig","cardSig");
            else require(method,"POST",f,"nonce","signature","roomSig");
            ch=challenges.get(key);
            need(ch!=null&&ch.token.equals(token)&&ch.nonce.equals(f.get("nonce"))&&now<ch.until,403);
            device=auth.device(token);
        }
        // CPU-heavy verification outside the transaction lock. Re-check its inputs before recording.
        var sig=dec(f.get("signature"));
        need(verify(device,Room.deviceBody(s.room,ch.nonce),sig),403);
        need(verify(s.witness,Room.attest(s.room,Room.commitment(ch.nonce,sig)),dec(f.get("roomSig"))),403);
        if(reader!=null){
            byte[] context=CardDesk.context(s.sid,s.room,ch.nonce,f.get("roomSig"));
            need(verify(reader,CardDesk.message(u.id(),context),dec(f.get("cardSig"))),403);
        }
        synchronized(book){
            need(challenges.get(key)==ch&&clock.getAsLong()<ch.until,403);
            need(device.equals(auth.device(token))&&reader==readers.get(s.sid),403);
            book.witness(token,s.sid);
            challenges.remove(key);
        }
        return Map.of("state","ROOM");
    }
    @Override public Map<String,String> call(String token,String method,String path,Map<String,String> f){
        if(path.equals("/campus/identity")){
            need(method.equals("POST"),405);
            return Map.of("token",identity.login(f));
        }
        if(path.startsWith("/campus/")&&(path.endsWith("/presence")||path.endsWith("/nonce"))){
            var endpoint=path.split("/",-1);need(endpoint.length==4,404);
            return evidence(token,endpoint[2],endpoint[3],method,f);
        }
        synchronized(book){
            Auth.User u=auth.require(token);
            if(path.equals("/sessions")||path.endsWith("/extend")||path.endsWith("/tickets")||path.endsWith("/code"))
                throw new Reject(403);
            if(path.startsWith("/sessions/"))return book.handle(token,method,path,f);
            String[] p=path.split("/",-1);
            need((p.length==3||p.length==4)&&p[1].equals("campus"),404);
            if(p.length==3){
                need(Set.of("home","history","terms","schedule").contains(p[2]),404);
                return lists(token,u,p[2],method,f);
            }
            Slot s=calendar.get(p[2]);String op=p[3];
            need(s!=null,404);
            need(u.teacher()&&visible(s,u,Map.of()),403);String base="/sessions/"+s.sid;
            switch(op){
                case "open" -> {
                    require(method,"POST",f,"mode");
                    long now=clock.getAsLong(),remaining=(s.start+s.seconds*1000L-now)/1000;
                    need(now>=s.start&&remaining>=30,409);
                    return book.handle(token,"POST","/sessions",Map.of("sid",s.sid,"mode",f.get("mode"),
                        "seconds",""+remaining,"students",String.join(",",s.initial)));
                }
                case "diff" -> {require(method,"GET",f);return diff(token,s);}
                case "apply" -> {
                    require(method,"POST",f,"digest");var d=diff(token,s);
                    need(d.get("digest").equals(f.get("digest"))&&d.get("remove").isEmpty()&&!d.get("add").isEmpty(),409);
                    return book.handle(token,"POST",base+"/extend",Map.of("add",d.get("add"),"version",d.get("version")));
                }
                case "search" -> {
                    require(method,"POST",f,"q");
                    String q=normalize(f.get("q"));need(!q.isBlank()&&q.length()<=100,400);
                    StringJoiner result=new StringJoiner(",");
                    for(String id:ids(book.handle(token,"GET",base,Map.of()))){
                        Subject item=directory.get(id);
                        String search=item==null?id:id+" "+item.name+" "+item.section;
                        if(normalize(search).contains(q))result.add(id);
                    }
                    return Map.of("ids",result.toString());
                }
                default -> throw new Reject(404);
            }
        }
    }
}
