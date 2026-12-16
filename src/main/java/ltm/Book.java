package ltm;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.*;
import java.util.*;
import java.util.function.LongSupplier;
import static ltm.Reject.need;

/** Sole transaction owner. All commands use the same monitor and one local encrypted H2 connection. */
final class Book implements AutoCloseable {
    private final Connection db;
    private final int maxRoster;
    private final boolean campus;
    private final boolean classroom;
    private final JoinCodes joins;
    boolean online(){return joins!=null;}
    private final Auth auth;
    private final LongSupplier clock;
    private final SecureRandom rng=new SecureRandom();
    private final Map<String,Ticket> tickets=new HashMap<>();
    private final Map<String,Ticket> latest=new HashMap<>();
    private long sweepDue;
    private final Map<String,Pin> codes=new HashMap<>();
    private final Map<String,Deque<Long>> guesses=new HashMap<>();
    private record Pin(String value,long until){}
    private record Lesson(String id,String owner,String course,long start,long end,long stop,
                          String state,boolean full,int counted,boolean assisted,boolean classroom,long retryUntil){
        String mode(){return classroom?"CLASS":full?"FULL":assisted?"ASSISTED":"SAMPLE";}
    }
    private static final class Ticket {
        final String sid,user,token;
        final byte[] up=Wire.random(32),down=Wire.random(32);
        long expiry;
        String entry="CODE6";
        byte[] rid;
        Ticket(String sid,String user,String token,long expiry){
            this.sid=sid;this.user=user;this.token=token;this.expiry=expiry;
        }
        void erase(){Arrays.fill(up,(byte)0);Arrays.fill(down,(byte)0);}
    }
    Book(Path location,String password,Auth auth,LongSupplier clock)throws SQLException{
        this(location,password,auth,clock,100);
    }
    /** The optional lab profile is chosen at startup and never by an HTTP field. */
    Book(Path location,String password,Auth auth,LongSupplier clock,int maxRoster)throws SQLException{
        this(location,password,auth,clock,maxRoster,false);
    }
    Book(Path location,String password,Auth auth,LongSupplier clock,int maxRoster,boolean campus)throws SQLException{
        this(location,password,auth,clock,maxRoster,campus,false);
    }
    /** Separate lab profile. A client cannot enable, disable or downgrade the policy. */
    static Book classroom(Path location,String password,Auth auth,LongSupplier clock)throws SQLException{
        return new Book(location,password,auth,clock,150,true,true);
    }
    private Book(Path location,String password,Auth auth,LongSupplier clock,int maxRoster,boolean campus,boolean classroom)throws SQLException{
        this(location,password,auth,clock,maxRoster,campus,classroom,null);
    }
    static Book online(Path location,String password,Auth auth,LongSupplier clock)throws SQLException{
        return online(location,password,auth,clock,new JoinCodes());
    }
    static Book online(Path location,String password,Auth auth,LongSupplier clock,JoinCodes codes)throws SQLException{
        return new Book(location,password,auth,clock,150,true,true,Objects.requireNonNull(codes));
    }
    private Book(Path location,String password,Auth auth,LongSupplier clock,int maxRoster,boolean campus,
                 boolean classroom,JoinCodes joins)throws SQLException{
        this.joins=joins;
        this.campus=campus;this.classroom=classroom;
        need(maxRoster==100||maxRoster==150,400);
        this.maxRoster=maxRoster;
        this.auth=auth;this.clock=clock;
        String target=location.toAbsolutePath().toString();
        need(!target.contains(";") && password.length()>=24 && !password.contains(" "),400);
        db=DriverManager.getConnection("jdbc:h2:file:"+target+
            ";CIPHER=AES;WRITE_DELAY=0;CACHE_SIZE=4096;TRACE_LEVEL_FILE=0;DB_CLOSE_ON_EXIT=FALSE",
            "lab",password+" "+password);
        try(Statement st=db.createStatement()){
            st.execute("""
              CREATE TABLE IF NOT EXISTS lessons(
               sid VARCHAR(16) PRIMARY KEY, owner_id VARCHAR(24) NOT NULL, course VARCHAR(16) NOT NULL,
               opened BIGINT NOT NULL, deadline BIGINT NOT NULL, stopped BIGINT,
               phase VARCHAR(10) NOT NULL CHECK(phase IN ('OPEN','REVIEW','FINAL')),
               full_check BOOLEAN NOT NULL, headcount INT, CHECK(deadline>opened))
            """);
            st.execute("""
              CREATE TABLE IF NOT EXISTS roster(
               sid VARCHAR(16) REFERENCES lessons(sid), student VARCHAR(24) NOT NULL,
               picked BOOLEAN NOT NULL DEFAULT FALSE, verdict VARCHAR(16), reason VARCHAR(120) DEFAULT '',
               PRIMARY KEY(sid,student))
            """);
            st.execute("""
              CREATE TABLE IF NOT EXISTS receipts(
               sid VARCHAR(16), student VARCHAR(24), recorded BIGINT NOT NULL,
               PRIMARY KEY(sid,student), FOREIGN KEY(sid,student) REFERENCES roster(sid,student))
            """);
            st.execute("""
              CREATE TABLE IF NOT EXISTS history(
               seq BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,sid VARCHAR(16) REFERENCES lessons(sid),
               ts BIGINT NOT NULL, actor VARCHAR(24) NOT NULL, operation VARCHAR(20) NOT NULL,
               student VARCHAR(24), note VARCHAR(120))
            """);
            st.execute("CREATE INDEX IF NOT EXISTS history_sid ON history(sid,seq)");
            st.execute("ALTER TABLE lessons ADD COLUMN IF NOT EXISTS assisted BOOLEAN DEFAULT FALSE NOT NULL");
            st.execute("ALTER TABLE lessons ADD COLUMN IF NOT EXISTS class_only BOOLEAN DEFAULT FALSE NOT NULL");
            st.execute("ALTER TABLE lessons ADD COLUMN IF NOT EXISTS retry_until BIGINT");
            st.execute("ALTER TABLE lessons ADD COLUMN IF NOT EXISTS room_name VARCHAR(20)");
            st.execute("CREATE INDEX IF NOT EXISTS student_lessons ON roster(student,sid)");
            st.execute("ALTER TABLE roster ADD COLUMN IF NOT EXISTS room_at BIGINT");
            st.execute("ALTER TABLE roster ADD COLUMN IF NOT EXISTS conflict_at BIGINT");
            st.execute("ALTER TABLE roster ADD COLUMN IF NOT EXISTS evidence_at BIGINT");
            st.execute("ALTER TABLE receipts ADD COLUMN IF NOT EXISTS via VARCHAR(8) DEFAULT 'UDP' NOT NULL");
            st.execute("ALTER TABLE receipts ADD COLUMN IF NOT EXISTS entry_mode VARCHAR(8) DEFAULT 'CODE6' NOT NULL");
        }catch(SQLException e){db.close();throw e;}
        db.setAutoCommit(false);
    }

    private PreparedStatement prepare(String sql,Object... args)throws SQLException{
        PreparedStatement q=db.prepareStatement(sql);
        for(int i=0;i<args.length;i++)q.setObject(i+1,args[i]);
        return q;
    }
    private int change(String sql,Object... args)throws SQLException{
        try(var q=prepare(sql,args)){return q.executeUpdate();}
    }
    private long scalar(String sql,Object... args)throws SQLException{
        try(var q=prepare(sql,args);var rs=q.executeQuery()){return rs.next()?rs.getLong(1):0;}
    }
    private void audit(String sid,long now,String actor,String action,String student,String note)throws SQLException {
        need(scalar("SELECT COUNT(*) FROM history WHERE sid=?",sid)<2048,409);
        change("INSERT INTO history(sid,ts,actor,operation,student,note) VALUES(?,?,?,?,?,?)",
            sid,now,actor,action,student,note);
    }
    private Lesson find(String sid,long now)throws SQLException{
        try(var q=prepare("SELECT * FROM lessons WHERE sid=?",sid);var rs=q.executeQuery()){
            need(rs.next(),404);
            long end=rs.getLong("deadline"),stop=rs.getLong("stopped");
            String phase=rs.getString("phase");
            if(phase.equals("OPEN")&&now>=end){
                stop=end;phase="REVIEW";
                change("UPDATE lessons SET phase='REVIEW',stopped=? WHERE sid=?",end,sid);
            }
            var lesson=new Lesson(sid,rs.getString("owner_id"),rs.getString("course"),rs.getLong("opened"),
                    end,stop,phase,rs.getBoolean("full_check"),
                    rs.getObject("headcount")==null?-1:rs.getInt("headcount"),rs.getBoolean("assisted"),
                    rs.getBoolean("class_only"),rs.getLong("retry_until"));
            need((campus||!lesson.assisted)&&classroom==lesson.classroom&&
                 (rs.getString("room_name")!=null)==online(),409);
            return lesson;
        }
    }
    private interface Action<T>{T execute()throws SQLException;}
    private <T>T transaction(Action<T> fn){
        try{T result=fn.execute();db.commit();return result;}
        catch(SQLException|RuntimeException e){
            try{db.rollback();}catch(SQLException failure){throw new Reject(503);}
            if(e instanceof Reject r)throw r;
            if(e instanceof SQLException)throw new Reject(503);
            throw (RuntimeException)e;
        }
    }
    private static int number(String n,int max){
        need(n!=null&&n.matches("[0-9]{1,6}"),400);
        int value=Integer.parseInt(n);
        need(value<=max,400);return value;
    }
    private static void fields(Map<String,String> form,String... names){
        need(form.keySet().equals(Set.of(names)),400);
    }
    private static String b64(byte[] value){return Base64.getUrlEncoder().withoutPadding().encodeToString(value);}
    private void forget(Ticket t){
        latest.remove(t.sid+":"+t.user,t);t.erase();
    }
    private void prune(long now){
        // Eligibility is checked at use time. The sweep only releases unreachable secrets.
        if(now<sweepDue)return;
        sweepDue=now+1000;
        tickets.values().removeIf(t->{
            if(now<t.expiry+15000)return false;
            forget(t);return true;
        });
        proofs.values().removeIf(pin->now>=pin.until);
        guesses.values().removeIf(q->q.isEmpty()||q.peekLast()<=now-60_000);
    }
    private void throttle(String handle,long now){
        var tries=guesses.computeIfAbsent(handle,k->new ArrayDeque<>());
        while(!tries.isEmpty()&&tries.peek()<=now-60_000)tries.remove();
        need(tries.size()<5,429);tries.add(now);
    }
    private String code(Lesson l,long now) {
        Pin pin=codes.get(l.id);
        if(pin==null||now>=pin.until){
            String value;
            do{value=String.format(Locale.ROOT,"%06d",rng.nextInt(1000000));}
            while(pin!=null&&value.equals(pin.value));
            pin=new Pin(value,now+30_000-(now-l.start)%30_000);
            codes.put(l.id,pin);
        }
        return pin.value;
    }
    private Map<String,String> create(Auth.User u,Map<String,String> f,long now)throws SQLException{
        need(u.teacher(),403);
        if(online())fields(f,"sid","students","mode","seconds","course","room");
        else fields(f,"sid","students","mode","seconds");
        String course=f.getOrDefault("course",u.course());
        need(auth.assigned(u,course),403);
        String sid=f.get("sid");
        need(sid.matches("[A-Z][A-Z0-9]{2,15}")&&(classroom?"CLASS".equals(f.get("mode")):
                Set.of("SAMPLE","FULL").contains(f.get("mode"))||campus&&"ASSISTED".equals(f.get("mode"))),400);
        int secs=number(f.get("seconds"),7200);
        String[] students=f.get("students").split(",",-1);
        need(secs>=30&&students.length<=maxRoster&&new HashSet<>(List.of(students)).size()==students.length,400);
        for(String id:students){
            need(!id.isBlank(),400);
            need(auth.studentIn(id,course),403);
        }
        need(scalar("SELECT COUNT(*) FROM lessons WHERE sid=?",sid)==0 &&
             scalar("SELECT COUNT(*) FROM lessons")<256,409);
        change("INSERT INTO lessons(sid,owner_id,course,opened,deadline,phase,full_check,class_only) VALUES(?,?,?,?,?,'OPEN',?,?)",
               sid,u.id(),course,now,now+secs*1000L,f.get("mode").equals("FULL"),classroom);
        if(online())change("UPDATE lessons SET room_name=? WHERE sid=?",f.get("room"),sid);
        if("ASSISTED".equals(f.get("mode")))change("UPDATE lessons SET assisted=TRUE WHERE sid=?",sid);
        for(String id:students)change("INSERT INTO roster(sid,student) VALUES(?,?)",sid,id);
        audit(sid,now,u.id(),"OPEN",null,f.get("mode"));
        return Map.of("sid",sid,"state","OPEN","deadline",Long.toString(now+secs*1000L));
    }
    private Map<String,String> issue(Lesson l,String user,String token,String input,long now)throws SQLException{
        need(l.state.equals("OPEN"),409);
        throttle("code:"+l.id+":"+user,now);
        need(code(l,now).equals(input),403);
        return grant(l,user,token,now,"CODE6");
    }
    private Map<String,String> grant(Lesson l,String user,String token,long now,String entry)throws SQLException{
        need(timestamp(l.id,user)==0,409);
        // Preserve the grace window for old datagrams without blocking a replacement grant.
        String key=l.id+":"+user;
        Ticket old=latest.get(key);
        need(old==null||!old.token.equals(token)||now>=old.expiry,409);
        String tid=b64(Wire.random(16));
        Ticket t=new Ticket(l.id,user,token,Math.min(now+10_000,l.end));
        t.entry=entry;
        tickets.put(tid,t);latest.put(key,t);
        return Map.of("sid",l.id,"tid",tid,"up",b64(t.up),"down",b64(t.down),"expires",Long.toString(t.expiry));
    }
    private long timestamp(String sid,String user)throws SQLException{
        return scalar("SELECT recorded FROM receipts WHERE sid=? AND student=?",sid,user);
    }
    private record Row(String student,long at,boolean picked,String decision,String reason,long room,long conflictAt,long evidenceAt){}
    private static final String ROSTER_QUERY="""
        SELECT r.student,b.recorded,r.picked,r.verdict,r.reason,r.room_at,r.conflict_at,r.evidence_at
        FROM roster r LEFT JOIN receipts b ON r.sid=b.sid AND r.student=b.student
        WHERE r.sid=?
        """;
    private static Row readRow(ResultSet rs)throws SQLException{
        long at=rs.getLong(2);
        String decision=rs.getString(4);
        if(decision==null)decision=at==0?"NO_RECORD":"UNCHECKED";
        return new Row(rs.getString(1),at,rs.getBoolean(3),decision,rs.getString(5),rs.getLong(6),rs.getLong(7),rs.getLong(8));
    }
    private Row studentRow(String sid,String student)throws SQLException{
        try(var q=prepare(ROSTER_QUERY+" AND r.student=?",sid,student);var rs=q.executeQuery()){
            need(rs.next(),400);
            return readRow(rs);
        }
    }
    private List<Row> roster(String sid)throws SQLException{
        List<Row> rows=new ArrayList<>();
        try(var q=prepare(ROSTER_QUERY+" ORDER BY r.student",sid);var rs=q.executeQuery()){
            while(rs.next())rows.add(readRow(rs));
        }
        return rows;
    }
    /** For an opened lesson the committed roster is authoritative, even after a directory refresh. */
    synchronized Map<String,Boolean> memberships(String token){
        var student=auth.require(token);
        need(campus&&!student.teacher(),403);
        return transaction(()->{
            Map<String,Boolean> result=new HashMap<>();
            try(var q=prepare("""
                SELECT l.sid, r.student FROM lessons l
                LEFT JOIN roster r ON r.sid=l.sid AND r.student=?
                """,student.id());var rows=q.executeQuery()){
                while(rows.next())result.put(rows.getString(1),rows.getString(2)!=null);
            }
            return result;
        });
    }
    synchronized Map<String,String> handle(String token,String method,String path,Map<String,String> f){
        if(campus&&path.endsWith("/deliver"))return deliver(token,method,path,f);
        return transaction(()->{
            var u=auth.require(token);
            long now=clock.getAsLong();prune(now);
            if(online()&&path.equals("/admit")){
                need(method.equals("POST"),405);
                need(!u.teacher(),403);
                return join(u,token,f,now);
            }
            if(path.equals("/sessions")){
                need(method.equals("POST"),405);return create(u,f,now);
            }
            String[] parts=path.split("/",-1);
            need((parts.length==3||parts.length==4)&&parts[1].equals("sessions")
                 &&parts[2].matches("[A-Z][A-Z0-9]{2,15}"),404);
            String sid=parts[2],op=parts.length==3?"board":parts[3];
            if(online())need(!op.equals("admit")&&!op.equals("batch"),404);
            Lesson l=find(sid,now);
            if(classroom)need(!Set.of("sample","triage","recount","proof","code","tickets").contains(op),409);
            boolean student=Set.of("tickets","me","appeal","proof").contains(op)||campus&&Set.of("detail","admit").contains(op);
            if(student)need(!u.teacher()&&auth.assigned(u,l.course)&&
                    scalar("SELECT COUNT(*) FROM roster WHERE sid=? AND student=?",sid,u.id())==1,403);
            else need(u.teacher()&&u.id().equals(l.owner)&&auth.assigned(u,l.course),403);
            if(classroom&&op.equals("exceptions")){
                need(method.equals("GET"),405);fields(f);
                // Keep the original list for FINAL. Missing technical evidence is not an accusation.
                var todo=new StringJoiner(",");
                var individual=new StringJoiner(",");
                int waiting=0,missing=0,signed=0;
                for(var row:roster(sid)){
                    if(row.decision.equals("SIGNED"))signed++;
                    if(settled(row))continue;
                    todo.add(row.student);
                    if(row.conflictAt>0||row.decision.equals("PENDING"))individual.add(row.student);
                    else if(row.at==0)missing++;
                    else waiting++;
                }
                return Map.of("ids",todo.toString(),"state",l.state,"version",version(sid),"retryUntil",""+l.retryUntil,
                    "reviewIds",individual.toString(),"waitingCount",""+waiting,"missingCount",""+missing,"signedCount",""+signed);
            }
            boolean read=Set.of("board","me","code","export","audit").contains(op)||campus&&Set.of("project","summary","detail").contains(op);
            need(method.equals(read?"GET":"POST"),405);
            if(read)fields(f);
            if(campus){
                switch(op){
                    case "project":return projection(l,now);
                    case "admit":return admit(l,u.id(),token,f,now);
                    case "summary":return summary(l);
                    case "detail":return detail(l,u.id(),now);
                    case "extend":return extend(l,u.id(),f,now);
                    case "batch":return batch(l,u.id(),token,f,now);
                }
            }
            switch(op){
                case "code":
                    need(l.state.equals("OPEN"),409);
                    return Map.of("code",code(l,now),"until",Long.toString(Math.min(l.end,codes.get(sid).until)));
                case "tickets":
                    fields(f,"code");
                    return issue(l,u.id(),token,f.get("code"),now);
                case "close":
                    fields(f);need(l.state.equals("OPEN"),409);
                    change("UPDATE lessons SET phase='REVIEW',stopped=? WHERE sid=?",now,sid);
                    audit(sid,now,u.id(),"CLOSE",null,"");
                    for(Ticket t:tickets.values())if(t.sid.equals(sid))t.expiry=Math.min(t.expiry,now);
                    return Map.of("state","REVIEW");
                default:return review(l,op,u.id(),token,f,now);
            }
        });
    }

    private record Proof(String value,long until,String token){}
    private final Map<String,Proof> proofs=new HashMap<>();
    private static boolean resolved(Row r){
        return Set.of("VERIFIED","DIRECT","MANUAL","ABSENT").contains(r.decision);
    }
    private static boolean settled(Row r){
        return resolved(r)||Set.of("PARTIAL","EXCUSED","WITHDRAWN").contains(r.decision)||
                r.at>0&&Set.of("SUPPORTED","SIGNED","ACCEPTED").contains(r.decision);
    }
    private static String reason(String s){
        need(s!=null && s.length()<=120 && !s.isBlank() && Character.isLetterOrDigit(s.charAt(0))
                && s.codePoints().noneMatch(c->Character.isISOControl(c)||Character.getType(c)==Character.FORMAT),400);
        return s;
    }
    private static String csvTime(long at){
        return at==0?"":java.time.Instant.ofEpochMilli(at).atOffset(java.time.ZoneOffset.ofHours(7))
             .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss.SSS",Locale.ROOT));
    }
    private static String report(String sid,List<Row> rows){
        var out=new StringBuilder("sid,student,recorded_at,decision,reason\r\n");
        for(Row r:rows)out.append(sid).append(',').append(r.student).append(',').append(csvTime(r.at))
             .append(',').append(r.decision).append(",\"").append(r.reason.replace("\"","\"\"")).append("\"\r\n");
        return out.toString();
    }
    private record Page(String audit,long next){}
    private Page history(String sid,long before)throws SQLException{
        StringBuilder s=new StringBuilder();
        int seen=0;
        long last=0L;
        // Read one extra row so a full final page never advertises an empty next page.
        try(var q=prepare("SELECT seq,ts,actor,operation,student,note FROM history WHERE sid=? AND seq<? ORDER BY seq DESC LIMIT 101",
                         sid,before==0?Long.MAX_VALUE:before);
            var rs=q.executeQuery()){
            while(rs.next()){
                if(seen++==100)return new Page(s.toString(),last);
                last=rs.getLong(1);
                for(int i=1;i<=6;i++){
                    if(i>1)s.append('\t');
                    s.append(Objects.toString(rs.getObject(i),""));
                }
                s.append('\n');
            }
        }
        return new Page(s.toString(),0L);
    }
    private String version(String sid)throws SQLException{
        return Long.toString(scalar("SELECT MAX(seq) FROM history WHERE sid=?",sid));
    }
    private Map<String,String> review(Lesson l,String op,String actor,String token,Map<String,String> f,long now)throws SQLException{
        String sid=l.id;
        if(op.equals("audit"))return Map.of("audit",history(sid,0).audit);
        if(op.equals("audit-page")){
            fields(f,"before");
            String before=f.get("before");
            need(before.matches("0|[1-9][0-9]{0,17}"),400);
            var page=history(sid,Long.parseLong(before));
            return Map.of("audit",page.audit,"next",Long.toString(page.next));
        }
        if(op.equals("me")){
            Row r=studentRow(sid,actor);
            return Map.of("student",actor,"sid",sid,"at",""+r.at,"decision",r.decision,
              "state",l.state,"picked",""+r.picked,"full",""+l.full,"reason",r.reason);
        }
        if(op.equals("board")){
            var rows=roster(sid);
            int logged=(int)rows.stream().filter(r->r.at!=0).count();
            StringJoiner sample=new StringJoiner(",");
            rows.stream().filter(Row::picked).forEach(r->sample.add(r.student));
            return Map.of("state",l.state,"logged",""+logged,"total",""+rows.size(),"sample",sample.toString(),
                "mode",online()?"ONLINE":l.mode(),"headcount",""+l.counted,"version",version(sid),
                "rows",report(sid,rows),"deadline",""+l.end);
        }

        if(op.equals("export")){
            need(l.state.equals("FINAL"),409);return Map.of("csv",report(sid,roster(sid)));
        }
        need(l.state.equals("REVIEW"),409);
        switch(op){
            case "retry" -> {
                need(classroom,404);fields(f,"version");
                need(version(sid).equals(f.get("version"))&&l.retryUntil==0&&now<l.stop+120_000,409);
                need(roster(sid).stream().anyMatch(r->r.at>0&&r.decision.equals("UNCHECKED")),409);
                change("UPDATE lessons SET retry_until=? WHERE sid=?",now+60_000,sid);
                audit(sid,now,actor,"RETRY",null,"Existing receipts only");
                return Map.of("until",""+(now+60_000),"version",version(sid));
            }
            case "appeal" -> {
                fields(f);Row r=studentRow(sid,actor);
                need(r.decision.equals("NO_RECORD")||r.decision.equals("UNCHECKED")||r.decision.equals("SUPPORTED")||
                        classroom&&r.decision.equals("ABSENT")||online()&&settled(r)&&!r.decision.equals("WITHDRAWN"),409);
                if(classroom)need(scalar("SELECT COUNT(*) FROM history WHERE sid=? AND student=? AND operation='APPEAL'",sid,actor)==0,409);
                change("UPDATE roster SET verdict='PENDING' WHERE sid=? AND student=?",sid,actor);
                audit(sid,now,actor,"APPEAL",actor,"");
                return Map.of("decision","PENDING");
            }
            case "triage" -> {return triage(l,actor,f,now);}
            case "sample" -> {
                need(!l.assisted,409);
                fields(f,"size","headcount");need(l.counted<0,409);
                var rows=roster(sid);
                int logged=(int)rows.stream().filter(r->r.at!=0).count();
                int size=number(f.get("size"),logged), count=number(f.get("headcount"),rows.size());
                need(logged==0||size>=1,400);
                List<String> ids=new ArrayList<>();
                for(Row r:rows)if(r.at>0)ids.add(r.student);
                Collections.shuffle(ids,rng);
                var sample=ids.subList(0,size);
                for(String student:sample)change("UPDATE roster SET picked=TRUE WHERE sid=? AND student=?",sid,student);
                boolean full=l.full||logged!=count;
                change("UPDATE lessons SET headcount=?,full_check=? WHERE sid=?",count,full,sid);
                audit(sid,now,actor,"SAMPLE",null,"count="+count+", k="+size+", logged="+logged);
                return Map.of("sample",String.join(",",sample),"mode",full?"FULL":"SAMPLE");
            }
            case "proof" -> {
                fields(f);Row r=studentRow(sid,actor);
                need(l.counted>=0&&r.at>0&&!resolved(r)&&(l.full||r.picked||r.decision.equals("PENDING")),409);
                String key=sid+":"+actor;
                Proof pin=proofs.get(key);
                if(pin==null||now>=pin.until||!token.equals(pin.token)){
                    pin=new Proof(String.format(Locale.ROOT,"%04d",rng.nextInt(10000)),now+45000,token);
                    proofs.put(key,pin);
                }
                return Map.of("pin",pin.value,"until",""+pin.until);
            }
            case "review" -> {
                fields(f,"student","decision","seen","reason","pin","version");
                need((classroom||l.counted>=0)&&version(sid).equals(f.get("version")),409);
                Row r=studentRow(sid,f.get("student"));
                need(!r.decision.equals("WITHDRAWN"),409);
                String decision=f.get("decision"),why=reason(f.get("reason"));
                String key=sid+":"+r.student;
                need(Set.of("ABSENT","DIRECT","VERIFIED","MANUAL","PENDING").contains(decision)||
                     online()&&Set.of("EXCUSED","PARTIAL").contains(decision),400);
                need(!classroom||!decision.equals("VERIFIED"),409);
                boolean positive=Set.of("DIRECT","VERIFIED","MANUAL","PARTIAL").contains(decision);
                need(f.get("seen").equals(positive?"yes":"no"),400);
                if(decision.equals("MANUAL"))need(r.at==0,409);
                if(decision.equals("DIRECT")||decision.equals("VERIFIED"))need(r.at!=0,409);
                if(decision.equals("VERIFIED")){
                    Proof proof=proofs.get(key);
                    throttle("proof:"+key,now);
                    need(proof!=null&&now<proof.until&&proof.value.equals(f.get("pin"))&&auth.active(proof.token),403);
                }else need(f.get("pin").isEmpty(),400);
                change("UPDATE roster SET verdict=?,reason=? WHERE sid=? AND student=?",decision,why,sid,r.student);
                audit(sid,now,actor,decision,r.student,why);
                // Opposite errors may cancel in the totals. Escalate even if the two totals match.
                boolean full=l.full||(l.assisted
                    ?decision.equals("ABSENT")&&r.at>0&&r.room>0
                    :decision.equals("MANUAL")||decision.equals("ABSENT")&&r.at!=0);
                if(classroom)full=false; // a discrepancy concerns that row, not the whole class
                if(!l.full&&full)escalate(sid);
                proofs.remove(key);
                return Map.of("decision",decision,"version",version(sid),"mode",full?"FULL":online()?"ONLINE":l.mode());
            }
            case "recount" -> {
                fields(f,"headcount","reason","version");
                need(l.counted>=0&&version(sid).equals(f.get("version")),409);
                int count=number(f.get("headcount"),(int)scalar("SELECT COUNT(*) FROM roster WHERE sid=?",sid));
                String why=reason(f.get("reason"));
                need(why.length()<=100,400);
                escalate(sid);
                change("UPDATE lessons SET headcount=? WHERE sid=?",count,sid);
                audit(sid,now,actor,"RECOUNT",null,l.counted+" -> "+count+" "+why);
                return Map.of("mode","FULL","headcount",""+count);
            }
            case "finalize" -> {
                if(online())fields(f,"version","confirm","acceptSigned");
                else fields(f,"version","confirm");
                need((classroom||l.counted>=0)&&f.get("confirm").equals(sid)&&version(sid).equals(f.get("version")),409);
                if(online())return approve(l,actor,number(f.get("acceptSigned"),maxRoster),now);
                int present=0,supported=0;
                for(Row r:roster(sid)){
                    if(classroom){
                        need(settled(r),409);
                        if(r.decision.equals("SUPPORTED"))supported++;
                        else if(!r.decision.equals("ABSENT"))present++;
                        continue;
                    }
                    boolean inferred=l.assisted&&!l.full&&!r.picked&&r.room>0&&r.at>0&&r.decision.equals("SUPPORTED");
                    need(!r.decision.equals("PENDING")&&(!(l.full||l.assisted||r.picked)||resolved(r)||inferred),409);
                    if(resolved(r)&&!r.decision.equals("ABSENT"))present++;
                    if(inferred)supported++;
                }
                if(l.full||l.assisted)need(present+supported==l.counted,409);
                change("UPDATE lessons SET phase='FINAL' WHERE sid=?",sid);
                audit(sid,now,actor,"FINAL",null,"verified="+present+(l.assisted||classroom?", supported="+supported:""));
                proofs.keySet().removeIf(k->k.startsWith(sid+":"));
                return Map.of("state","FINAL");
            }
            default -> throw new Reject(404);
        }
    }

    /** A teacher must confirm the current version and count. No missing row becomes an absence. */
    private Map<String,String> approve(Lesson l,String actor,int expected,long now)throws SQLException{
        var rows=roster(l.id);
        need(rows.stream().allMatch(Book::settled),409);
        need(rows.stream().filter(r->r.decision.equals("SIGNED")).count()==expected,409);
        for(var row:rows)if(row.decision.equals("SIGNED")){
            change("UPDATE roster SET verdict='ACCEPTED' WHERE sid=? AND student=?",l.id,row.student);
            audit(l.id,now,actor,"ACCEPTED",row.student,"Approved digital submission");
        }
        change("UPDATE lessons SET phase='FINAL' WHERE sid=?",l.id);
        audit(l.id,now,actor,"FINAL",null,"approved digital="+expected);
        return Map.of("state","FINAL","accepted",""+expected);
    }
    private final Admission admission=new Admission();
    private Map<String,String> projection(Lesson l,long now){
        need(l.state.equals("OPEN"),409);
        if(online())return joins.project(l.id,l.start,l.end,now);
        return admission.project(l.id,l.start,l.end,now);
    }
    private Map<String,String> join(Auth.User user,String token,Map<String,String> f,long now)throws SQLException{
        // Shared hotspots are common. Throttle guesses per account, never by egress IP.
        var failed=guesses.computeIfAbsent("join:"+user.id(),k->new ArrayDeque<>());
        while(!failed.isEmpty()&&failed.peek()<=now-60_000)failed.remove();
        need(failed.size()<3,429);
        Lesson l;
        try{
            l=find(joins.resolve(f,now),now);
            need(l.state.equals("OPEN")&&auth.assigned(user,l.course)&&
                scalar("SELECT COUNT(*) FROM roster WHERE sid=? AND student=? AND COALESCE(verdict,'')<>'WITHDRAWN'",l.id,user.id())==1,403);
        }catch(Reject ex){
            if(ex.code==403)failed.add(now);
            throw ex;
        }
        if(joins.requiresNext(l.id,user.id(),token))return Map.of("sid",l.id,"state","NEXT_FRAME");
        var grant=grant(l,user.id(),token,now,f.containsKey("qr")?"QR":"CODE6");
        var out=new HashMap<>(grant);
        out.put("budgetMs",""+(Long.parseLong(grant.get("expires"))-now));
        return Map.copyOf(out);
    }
    private Map<String,String> admit(Lesson l,String user,String token,Map<String,String> f,long now)throws SQLException{
        need(l.state.equals("OPEN"),409);
        String entry=admission.validate(l.id,user,f,now);
        throttle("admit:"+l.id+":"+user,now);
        var grant=grant(l,user,token,now,entry);
        if(!classroom)return grant;
        var fields=new HashMap<>(grant);
        fields.put("budgetMs",""+(Long.parseLong(grant.get("expires"))-now));
        return Map.copyOf(fields);
    }
    private Map<String,String> deliver(String token,String method,String path,Map<String,String> f){
        need(method.equals("POST"),405);fields(f,"frame");
        var user=auth.require(token);
        byte[] data;
        try{data=Base64.getUrlDecoder().decode(f.get("frame"));}catch(IllegalArgumentException e){throw new Reject(400);}
        need(data.length==Wire.REQUEST&&b64(data).equals(f.get("frame")),400);
        var target=tickets.get(b64(Arrays.copyOfRange(data,2,18)));
        need(target!=null&&target.token.equals(token)&&target.user.equals(user.id())&&
                path.equals("/sessions/"+target.sid+"/deliver"),403);
        byte[] reply=accept(data,"HTTPS");
        need(reply!=null,409);return Map.of("ack",b64(reply));
    }
    private Map<String,String> detail(Lesson l,String actor,long now)throws SQLException{
        var r=studentRow(l.id,actor);
        String via="NONE",entry="NONE";
        try(var q=prepare("SELECT via,entry_mode FROM receipts WHERE sid=? AND student=?",l.id,actor);
            var rs=q.executeQuery()){
            if(rs.next()){via=rs.getString(1);entry=rs.getString(2);}
        }
        long judged=scalar("SELECT MAX(ts) FROM history WHERE sid=? AND student=? "+
                "AND operation IN ('DIRECT','ABSENT','VERIFIED','MANUAL','PARTIAL','EXCUSED','ACCEPTED')",l.id,actor);
        var fields=Map.of("sid",l.id,"state",l.state,"at",""+r.at,"room",""+r.room,"via",via,"entry",entry,
            "decision",r.decision,"judged",""+judged,"mode",online()?"ONLINE":l.mode());
        if(!classroom)return fields;
        // Separate receipt, confirmation and teacher action. The UI clock grants no authority.
        long last=scalar("SELECT MAX(ts) FROM history WHERE sid=? AND student=? AND operation='CONFIRM'",l.id,actor);
        long left=l.state.equals("REVIEW")&&r.at>0&&r.decision.equals("UNCHECKED")?Math.max(0,l.retryUntil-now):0;
        var data=new HashMap<>(fields);
        data.put("conflictAt",""+r.conflictAt);
        data.put("evidenceAt",""+r.evidenceAt);
        data.put("lastConfirmedAt",Long.toString(last));
        data.put("retryRemainingMs",Long.toString(left));
        return Map.copyOf(data);
    }
    private Map<String,String> summary(Lesson l)throws SQLException{
        var list=roster(l.id);
        int receipts=0,rooms=0,supported=0,present=0,absent=0;
        // PENDING also covers device changes and evidence conflicts. Count only unresolved appeals.
        long appeals=scalar("""
            SELECT COUNT(DISTINCT h.student) FROM history h
            JOIN roster r ON r.sid=h.sid AND r.student=h.student
            WHERE h.sid=? AND h.operation='APPEAL' AND r.verdict='PENDING'
              AND NOT EXISTS (SELECT 1 FROM history d WHERE d.sid=h.sid AND d.student=h.student
                  AND d.seq>h.seq AND d.operation IN ('ABSENT','MANUAL','DIRECT','VERIFIED','PARTIAL','EXCUSED','ACCEPTED'))
            """,l.id);
        for(var row:list){
            if(row.at>0)receipts++;if(row.room>0)rooms++;
            if(row.decision.equals("SUPPORTED"))supported++;
            if(row.decision.equals("ABSENT"))absent++;
            else if(resolved(row))present++;
        }
        if(online()){
            Map<String,Integer> tally=new HashMap<>();
            for(var row:list)tally.merge(row.decision,1,Integer::sum);
            var counts=new HashMap<String,String>();
            for(String outcome:List.of("SIGNED","ACCEPTED","PARTIAL","EXCUSED","WITHDRAWN"))
                counts.put(outcome.toLowerCase(Locale.ROOT),""+tally.getOrDefault(outcome,0));
            counts.put("present",""+present);
            counts.put("absent",""+absent);
            counts.put("received",""+receipts);
            counts.put("pending",""+list.stream().filter(r->!settled(r)).count());
            counts.put("appeals",""+appeals);
            counts.put("total",""+list.size());
            counts.put("state",l.state);
            counts.put("mode","ONLINE");
            counts.put("version",version(l.id));
            return Map.copyOf(counts);
        }
        return Map.ofEntries(Map.entry("mode",online()?"ONLINE":l.mode()),Map.entry("state",l.state),Map.entry("total",""+list.size()),
            Map.entry("received",""+receipts),Map.entry("room",""+rooms),Map.entry("supported",""+supported),
            Map.entry("present",""+present),Map.entry("absent",""+absent),Map.entry("appeals",""+appeals),
            Map.entry("pending",""+(list.size()-supported-absent-present)),Map.entry("version",version(l.id)));
    }
    /**
     * Withdrawals come only from the trusted local directory. Retain timestamps,
     * revoke outstanding tickets and require teacher approval for additions.
     */
    synchronized void refreshMemberships(String sid,List<String> ids){
        need(online(),409);
        Set<String> allowed=Set.copyOf(ids);
        Set<String> removed=transaction(()->{
            Set<String> revoke=new HashSet<>();
            if(scalar("SELECT COUNT(*) FROM lessons WHERE sid=?",sid)==0)return revoke;
            long now=clock.getAsLong();
            Lesson lesson=find(sid,now);
            need(lesson.state.equals("OPEN")&&!allowed.isEmpty(),409);
            for(var row:roster(sid)){
                if(row.decision.equals("WITHDRAWN")){
                    need(!allowed.contains(row.student),409);
                }else if(!allowed.contains(row.student)){
                    change("UPDATE roster SET verdict='WITHDRAWN',reason='Roster update' WHERE sid=? AND student=?",
                            sid,row.student);
                    revoke.add(row.student);
                    audit(sid,now,"DIRECTORY","WITHDRAW",row.student,"Roster update");
                }
            }
            return revoke;
        });
        tickets.values().removeIf(t->{
            if(!t.sid.equals(sid)||!removed.contains(t.user))return false;
            forget(t);
            return true;
        });
    }
    private Map<String,String> extend(Lesson l,String actor,Map<String,String> f,long now)throws SQLException{
        fields(f,"version","add");
        need(l.state.equals("OPEN")&&version(l.id).equals(f.get("version")),409);
        var ids=f.get("add").split(",",-1);
        need(roster(l.id).size()+ids.length<=maxRoster,400);
        for(var id:ids){
            need(auth.studentIn(id,l.course),403);
            need(scalar("SELECT COUNT(*) FROM roster WHERE sid=? AND student=?",l.id,id)==0,409);
            change("INSERT INTO roster(sid,student) VALUES(?,?)",l.id,id);
            audit(l.id,now,actor,"ADD",id,"Approved roster change");
        }
        return Map.of("version",version(l.id),"added",""+ids.length);
    }
    private Map<String,String> batch(Lesson l,String actor,String token,Map<String,String> f,long now)throws SQLException{
        fields(f,"direct","manual","absent","confirm","version","reason");
        need(l.state.equals("REVIEW")&&(classroom||l.counted>=0)&&l.id.equals(f.get("confirm"))&&version(l.id).equals(f.get("version")),409);
        var choices=new LinkedHashMap<String,String>();
        for(String field:List.of("direct","manual","absent")){
            if(f.get(field).isEmpty())continue;
            for(String id:f.get(field).split(",",-1))
                need(!id.isEmpty()&&choices.put(id,field.toUpperCase(Locale.ROOT))==null,400);
        }
        need(!choices.isEmpty()&&choices.size()<=maxRoster,400);
        for(var item:choices.entrySet()){
            String id=item.getKey(),decision=item.getValue();
            var r=studentRow(l.id,id);
            need(r.conflictAt==0&&(r.decision.equals("UNCHECKED")||r.decision.equals("NO_RECORD")),409);
            review(find(l.id,now),"review",actor,token,Map.of("student",id,"decision",decision,
                    "seen",decision.equals("ABSENT")?"no":"yes","reason",f.get("reason"),"pin","","version",version(l.id)),now);
        }
        return Map.of("changed",""+choices.size(),"version",version(l.id),"mode",find(l.id,now).mode());
    }
    // This check and the subsequent write always run under the receipt ledger's monitor.
    // The QR and network adapter never receive a JDBC connection or a way to write verdicts.
    record Window(long recorded,long end,boolean retry){}
    private Window eligible(String token,String sid,long now)throws SQLException{
        need(classroom,404);
        var u=auth.require(token);
        var l=find(sid,now);
        need(!u.teacher()&&auth.assigned(u,l.course)&&
            scalar("SELECT COUNT(*) FROM roster WHERE sid=? AND student=?",sid,u.id())==1,403);
        boolean retry=l.state.equals("REVIEW")&&now<l.retryUntil;
        need(l.state.equals("OPEN")||retry,409);
        var row=studentRow(sid,u.id());
        need(row.at>0&&row.decision.equals("UNCHECKED"),409);
        return new Window(row.at,retry?l.retryUntil:l.end,retry);
    }
    synchronized Window eligible(String token,String sid){
        return transaction(()->eligible(token,sid,clock.getAsLong()));
    }
    // Lab rule, not a university policy. A late proof can never change receipt time.
    static final long MAX_AUTOMATIC_DELAY_MS=90_000;
    /**
     * An authenticated signature is evidence about a key only. Overlapping check-in
     * windows in different scheduled rooms trigger review, never a fraud verdict.
     */
    synchronized String confirmSigned(String token,String sid,Window expected,long expires){
        need(online(),409);
        return transaction(()->{
            long now=clock.getAsLong();
            String id=auth.require(token).id();
            need(now<expires&&expected.equals(eligible(token,sid,now)),409);
            var conflicts=new ArrayList<String>();
            try(var q=prepare("""
                    SELECT other.sid FROM lessons here
                    JOIN lessons other ON other.room_name<>here.room_name
                     AND other.opened<COALESCE(here.stopped,here.deadline)
                     AND here.opened<COALESCE(other.stopped,other.deadline)
                    JOIN roster r ON r.sid=other.sid
                    WHERE here.sid=? AND r.student=? AND r.evidence_at IS NOT NULL AND r.verdict<>'WITHDRAWN'
                    """,sid,id);var rs=q.executeQuery()){
                while(rs.next())conflicts.add(rs.getString(1));
            }
            boolean late=now-expected.recorded>MAX_AUTOMATIC_DELAY_MS;
            String decision=conflicts.isEmpty()&&!late?"SIGNED":"PENDING";
            String reason=!conflicts.isEmpty()?"Overlapping rooms":late?"Delayed signature":"";
            change("UPDATE roster SET verdict=?,evidence_at=?,reason=? WHERE sid=? AND student=?",
                    decision,now,reason,sid,id);
            audit(sid,now,id,"CONFIRM",id,decision);
            if(!conflicts.isEmpty()){
                change("UPDATE roster SET conflict_at=? WHERE sid=? AND student=?",now,sid,id);
                audit(sid,now,id,"OVERLAP",id,reason);
                for(String other:conflicts){
                    int changed=change("""
                        UPDATE roster SET verdict='PENDING',conflict_at=?,reason=?
                        WHERE sid=? AND student=? AND verdict='SIGNED'
                          AND EXISTS (SELECT 1 FROM lessons WHERE sid=? AND phase<>'FINAL')
                        """,now,reason,other,id,other);
                    if(changed==1)audit(other,now,id,"OVERLAP",id,reason);
                }
            }
            return decision;
        });
    }
    synchronized void outside(String token,String sid,Window expected,long expires,long observed){
        transaction(()->{
            long now=clock.getAsLong();
            need(now<expires&&observed>=expected.recorded&&observed<=now&&now-observed<=5000
                &&eligible(token,sid,now).equals(expected),409);
            String id=auth.require(token).id();
            if(change("UPDATE roster SET conflict_at=?,reason='ZONE_CONFLICT' WHERE sid=? AND student=? "+
                    "AND conflict_at IS NULL AND verdict IS NULL",observed,sid,id)==1)
                audit(sid,now,id,"OUTSIDE",id,"Signed observation outside classroom");
            return null;
        });
    }
    synchronized String resolveLocation(String token,String sid,Window expected,long expires,long observed,WifiZone.Reading fix){
        return transaction(()->{
            long now=clock.getAsLong();
            var eligibility=eligible(token,sid,now);
            need(eligibility.equals(expected)&&now<expires,409);
            need(observed>=eligibility.recorded&&observed<=now&&now-observed<=5_000,409);
            need(fix.observed()>=eligibility.recorded&&fix.observed()<=now&&now-fix.observed()<=5_000,409);
            var id=auth.require(token).id();
            if(fix.match()==WifiZone.Match.OUTSIDE){
                need(change("UPDATE roster SET verdict='PENDING',reason='LOCATION_CONFLICT',"+
                    "conflict_at=COALESCE(conflict_at,?) WHERE sid=? AND student=? AND verdict IS NULL",
                    fix.observed(),sid,id)==1,409);
                audit(sid,now,id,"OUTSIDE",id,"Signed location conflicts with AP mapping");
                return "PENDING";
            }
            need(fix.match()==WifiZone.Match.INSIDE,409);
            boolean conflict=scalar("SELECT COUNT(*) FROM roster WHERE sid=? AND student=? AND conflict_at IS NOT NULL",sid,id)>0;
            boolean late=now-eligibility.recorded>MAX_AUTOMATIC_DELAY_MS;
            String reason=conflict?"ZONE_CONFLICT":late?"LATE_PROOF":"Device and network";
            String verdict=conflict||late?"PENDING":"SUPPORTED";
            need(change("UPDATE roster SET verdict=?,reason=?,evidence_at=? "+
                "WHERE sid=? AND student=? AND verdict IS NULL",verdict,reason,Math.min(observed,fix.observed()),sid,id)==1,409);
            if(conflict||late)audit(sid,now,id,"CHECK_TIME",id,reason);
            else audit(sid,now,id,"CONFIRM",id,eligibility.retry?"Retry":"Open");
            return verdict;
        });
    }
    // MOVE is serialized with receipts. Historic FINAL rows and original timestamps survive.
    synchronized void retire(String id){
        transaction(()->{
            long now=clock.getAsLong();
            var affected=new ArrayList<String>();
            try(var q=prepare("SELECT r.sid FROM roster r JOIN lessons l ON r.sid=l.sid "+
                    "WHERE r.student=? AND l.phase<>'FINAL' AND (r.room_at IS NOT NULL OR "+
                    "(l.class_only AND r.verdict IN ('SUPPORTED','SIGNED')))",id);var rs=q.executeQuery()){
                while(rs.next())affected.add(rs.getString(1));
            }
            for(String sid:affected){
                change("UPDATE roster SET room_at=NULL WHERE sid=? AND student=?",sid,id);
                change("UPDATE roster SET verdict='PENDING',reason='Device change',picked=TRUE "+
                        "WHERE sid=? AND student=? AND verdict IN ('SUPPORTED','SIGNED')",sid,id);
                audit(sid,now,id,"DEVICE_CHANGE",id,"");
            }
            return null;
        });
        tickets.values().removeIf(t->{if(!t.user.equals(id))return false;forget(t);return true;});
        proofs.keySet().removeIf(k->k.endsWith(":"+id));
    }
    // Internal only. The optional HTTPS adapter verifies both signatures before this call.
    synchronized void witness(String token,String sid){
        transaction(()->{
            need(campus,404);
            var actor=auth.require(token);
            long now=clock.getAsLong();
            var l=find(sid,now);
            need(!actor.teacher()&&l.course.equals(actor.course()),403);
            need(l.assisted&&l.state.equals("OPEN"),409);
            need(change("UPDATE roster SET room_at=? WHERE sid=? AND student=? AND room_at IS NULL",
                    now,sid,actor.id())==1,409);
            audit(sid,now,actor.id(),"ROOM",actor.id(),"");
            return null;
        });
    }
    private void escalate(String sid)throws SQLException{
        change("UPDATE lessons SET full_check=TRUE WHERE sid=?",sid);
        change("UPDATE roster SET verdict=NULL,reason='' WHERE sid=? AND verdict='SUPPORTED'",sid);
    }
    private Map<String,String> triage(Lesson l,String actor,Map<String,String> f,long now)throws SQLException{
        String sid=l.id;
        need(campus&&l.assisted&&!l.full&&l.counted<0,409);
        fields(f,"headcount","trusted","version");
        need(version(sid).equals(f.get("version")),409);
        need(Set.of("yes","no").contains(f.get("trusted")),400);
        var all=roster(sid);
        int count=number(f.get("headcount"),all.size());
        var matches=new ArrayList<String>();
        for(Row r:all)if(r.at>0&&r.room>0&&!r.decision.equals("PENDING"))matches.add(r.student);
        boolean full=f.get("trusted").equals("no")||matches.isEmpty()||matches.size()>count;
        Collections.shuffle(matches,rng);
        int k=full?0:Math.min(matches.size(),3);
        var auto=full?Set.<String>of():new HashSet<>(matches.subList(k,matches.size()));
        var todo=new StringJoiner(",");
        for(Row r:all){
            if(auto.contains(r.student)){
                change("UPDATE roster SET verdict='SUPPORTED',reason='Receipt + room' WHERE sid=? AND student=?",sid,r.student);
            }else{
                change("UPDATE roster SET picked=TRUE WHERE sid=? AND student=?",sid,r.student);
                todo.add(r.student);
            }
        }
        change("UPDATE lessons SET headcount=?,full_check=? WHERE sid=?",count,full,sid);
        audit(sid,now,actor,"TRIAGE",null,"count="+count+", pairs="+matches.size()+", k="+k+
                ", trusted="+f.get("trusted")+", full="+full);
        return Map.of("sample",todo.toString(),"mode",full?"FULL":"ASSISTED","matched",""+matches.size(),
                "supported",""+auto.size(),"audit",""+k,"version",version(sid));
    }
    synchronized byte[] udp(byte[] p){return accept(p,"UDP");}
    private record Checked(Ticket ticket,Wire.Msg msg,long at){
        byte[] reply(Answer ack){return Wire.seal(ticket.down,msg.tid,msg.rid,ack.status,ack.at);}
    }
    private Checked authenticate(byte[] p,long now){
        if(p.length!=Wire.REQUEST||p[0]!=2||p[1]!=1)return null;
        Ticket t=tickets.get(b64(Arrays.copyOfRange(p,2,18)));
        if(t==null||now>=t.expiry+15_000)return null;
        Wire.Msg m=Wire.open(t.up,p,1);
        if(m==null||(t.rid!=null&&!Arrays.equals(t.rid,m.rid)))return null;
        try{
            if(!auth.require(t.token).id().equals(t.user))return null;
            t.rid=m.rid;
            return new Checked(t,m,now);
        }catch(Reject inactive){return null;}
    }
    private byte[] accept(byte[] p,String via){
        long now=clock.getAsLong();prune(now);
        Checked c=authenticate(p,now);
        if(c==null)return null;
        try{return c.reply(transaction(()->record(c.ticket,c.at,via)));}
        catch(Reject deniedOrFailed){return null;}
    }
    /** Commit at most 32 already queued messages together. A failed transaction emits zero replies. */
    synchronized byte[][] group(List<byte[]> frames){
        int n=frames.size();need(n>0&&n<=32,400);
        prune(clock.getAsLong());
        var ack=new Answer[n];var checked=new Checked[n];var replies=new byte[n][];
        try{
            transaction(()->{
                for(int i=0;i<n;i++){
                    var c=authenticate(frames.get(i),clock.getAsLong());
                    if(c==null)continue;
                    checked[i]=c;
                    ack[i]=record(c.ticket,c.at,"UDP");
                }
                return null;
            });
        }catch(Reject failed){return replies;}
        for(int i=0;i<n;i++)if(checked[i]!=null)replies[i]=checked[i].reply(ack[i]);
        return replies;
    }
    private record Answer(int status,long at){}
    private Answer record(Ticket t,long now,String via)throws SQLException{
        Lesson l=find(t.sid,now);
        long at=timestamp(t.sid,t.user);
        if(at!=0)return new Answer(Wire.ALREADY_RECORDED,at);
        if(!l.state.equals("OPEN"))return new Answer(Wire.CLOSED,0);
        if(now>=t.expiry)return new Answer(Wire.TICKET_EXPIRED,0);
        change("INSERT INTO receipts(sid,student,recorded,via,entry_mode) VALUES(?,?,?,?,?)",t.sid,t.user,now,via,t.entry);
        return new Answer(Wire.RECORDED,now);
    }
    @Override public synchronized void close()throws SQLException{
        tickets.values().forEach(Ticket::erase);tickets.clear();latest.clear();db.close();
    }
}
