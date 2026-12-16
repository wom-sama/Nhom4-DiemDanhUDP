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
                        String room,List<String> initial){}
    private final Map<String,Subject> directory=new HashMap<>();
    private final Map<String,Slot> calendar=new TreeMap<>();
    private final Map<String,List<String>> latest=new HashMap<>();
    private final Auth auth;
    private final Book book;
    private final LongSupplier clock;
    private final Federation identity;
    Campus(Auth auth,Book book,PublicKey issuer,LongSupplier time){
        this.auth=auth;this.book=book;clock=time;
        identity=book.online()?null:new Federation(auth,book,Objects.requireNonNull(issuer),time);
    }
    // Installed by the fixture, never by a request.
    void person(String id,String name,String section){directory.put(id,new Subject(name,section));}
    void slot(String sid,String term,String course,String owner,long start,int seconds,String room,List<String> ids){
        need(sid.matches("[A-Z][A-Z0-9]{2,15}")&&term.matches("[A-Z0-9]{2,16}")&&room.matches("[A-Z0-9]{1,20}")
             &&!calendar.containsKey(sid)&&seconds>=30&&seconds<=7200&&new HashSet<>(ids).size()==ids.size(),400);
        calendar.put(sid,new Slot(sid,term,course,owner,start,seconds,room,List.copyOf(ids)));
        latest.put(sid,List.copyOf(ids));
    }
    void refresh(String sid,List<String> ids){
        synchronized(book){
            var s=calendar.get(sid);
            need(s!=null&&ids.size()<=150&&new HashSet<>(ids).size()==ids.size(),400);
            for(String id:ids)need(auth.studentIn(id,s.course),403);
            if(book.online())book.refreshMemberships(sid,ids);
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
        for(String row:b.get("rows").split("\r\n")){
            if(row.startsWith("sid,"))continue;
            var fields=row.split(",",5);
            if(!fields[3].equals("WITHDRAWN"))rows.add(fields[1]);
        }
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
        if(!auth.assigned(u,s.course))return false;
        if(u.teacher())return s.owner.equals(u.id());
        Boolean approved=memberships.get(s.sid);
        return approved!=null?approved:s.initial.contains(u.id())||latest.get(s.sid).contains(u.id());
    }
    private Map<String,String> lists(String token,Auth.User u,String op,String method,Map<String,String> f){
        boolean post=op.equals("history")||op.equals("schedule");
        if(post)require(method,"POST",f,"term");else require(method,"GET",f);
        if(book.online()&&!u.teacher()&&op.equals("home"))return Map.of("action","SCAN");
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
                if(u.teacher()&&book.online())rows.add(String.join("|",s.sid,""+s.start,d.get("received"),
                    d.get("present"),d.get("accepted"),d.get("absent"),d.get("excused"),d.get("partial"),d.get("withdrawn"),d.get("version")));
                else if(u.teacher())rows.add(s.sid+"|"+s.start+"|"+d.get("received")+"|"+d.get("present")+"|"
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
    @Override public Map<String,String> call(String token,String method,String path,Map<String,String> f){
        if(path.equals("/campus/identity")){
            need(method.equals("POST"),405);
            need(identity!=null,404);
            return Map.of("token",identity.login(f));
        }
        synchronized(book){
            Auth.User u=auth.require(token);
            if(path.equals("/sessions")||path.endsWith("/extend")||path.endsWith("/tickets")||path.endsWith("/code"))
                throw new Reject(403);
            if(book.online()&&path.equals("/admit")){
                var grant=new HashMap<>(book.handle(token,method,path,f));
                var s=calendar.get(grant.get("sid"));
                need(s!=null,409);
                grant.put("term",s.term);
                grant.put("course",s.course);
                grant.put("room",s.room);
                grant.put("start",""+s.start);
                return Map.copyOf(grant);
            }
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
                    if(book.online()){
                        var roster=latest.get(s.sid);
                        need(!roster.isEmpty(),409);
                        return book.handle(token,"POST","/sessions",Map.of("sid",s.sid,"mode",f.get("mode"),
                            "seconds",""+remaining,"students",String.join(",",roster),"room",s.room,"course",s.course));
                    }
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
