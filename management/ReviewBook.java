package ltm;

import java.nio.file.*;
import java.sql.*;
import java.util.*;

/**
 * Offline study with a fixed semester and synthetic, authenticated identities.
 * Never publish this fixture as an HTTP handler. It does not authenticate callers.
 * Raw marks are immutable. A revision selects a round and stores only review overrides.
 */
final class ReviewBook implements AutoCloseable {
    static final class Rule extends RuntimeException {Rule(String code){super(code);}}
    record Mark(String student,String at,String decision) {}
    record Result(String source,Mark mark) {}
    record Delta(int verdicts,int gainedTimes,int lostOrChangedTimes) {}
    record Diff(Set<String> added,Set<String> removed) {}
    record Stats(int version,int rounds,int size,int open,int present,int absent,int undecided) {}
    record Term(int lessons,int rounds,int rows,int present,int absent,int undecided,int open) {}
    private static void need(boolean ok,String code){if(!ok)throw new Rule(code);}
    private static boolean id(String text){return text!=null&&text.matches("SV(?:0[1-9]|[1-9][0-9]|1[0-4][0-9]|150)");}
    static String parseQR(String text,String sid){
        need(sid!=null&&sid.matches("[A-Z][A-Z0-9]{2,15}"),"INPUT");
        need(text!=null&&text.matches("LTM2\\|"+sid+"\\|[0-9]{6}"),"INPUT");
        return text.substring(text.length()-6);
    }
    static Diff diff(Set<String> before,String csv){
        need(before!=null && before.size()<=150&&before.stream().allMatch(ReviewBook::id),"INPUT");
        need(csv!=null&&csv.length()<=4096,"INPUT");
        var lines=csv.lines().toList();
        need(lines.size()>=2 && lines.size()<=151 && lines.getFirst().equals("student"),"INPUT");
        Set<String> now=new TreeSet<>();
        for(String s:lines.subList(1,lines.size()))need(id(s)&&now.add(s),"INPUT");
        var missing=new TreeSet<>(before);missing.removeAll(now);
        now.removeAll(before);
        return new Diff(Set.copyOf(now),Set.copyOf(missing));
    }

    private final Connection db;
    private static final Map<String,String> TEACHER=Map.of("S5","gv5","S6","gv6");
    private static final Map<String,String> APPROVER=Map.of("S5","rv5","S6","rv6");
    static boolean isReviewer(String id,String course){
        return id!=null&&id.equals(APPROVER.get(course));
    }
    private static void owner(String user,String course){
        need(user!=null&&user.equals(TEACHER.get(course)),"FORBIDDEN");
    }
    private static void reason(String note){
        need(note!=null && note.matches("[\\p{L}\\p{N}][^\\p{Cc}\\p{Cf}]{0,119}"),"REASON");
    }
    ReviewBook(Path p,String password)throws SQLException{
        String file=p.toAbsolutePath().toString();
        need(!file.contains(";")&&password!=null&&password.matches("[A-Za-z0-9-]{24,80}"),"INPUT");
        db=DriverManager.getConnection("jdbc:h2:file:"+file+
                ";CIPHER=AES;WRITE_DELAY=0;CACHE_SIZE=4096;TRACE_LEVEL_FILE=0;DB_CLOSE_ON_EXIT=FALSE",
                "study",password+" "+password);
        try(var s=db.createStatement()){
            s.execute("CREATE TABLE IF NOT EXISTS school(lesson VARCHAR(16) PRIMARY KEY,course VARCHAR(10) NOT NULL)");
            s.execute("CREATE TABLE IF NOT EXISTS attempts(sid VARCHAR(16) PRIMARY KEY,lesson VARCHAR(16) REFERENCES school(lesson))");
            s.execute("""
                CREATE TABLE IF NOT EXISTS facts(sid VARCHAR(16) REFERENCES attempts(sid), student VARCHAR(8),
                  stamp VARCHAR(12) NOT NULL, verdict VARCHAR(20) NOT NULL, PRIMARY KEY(sid,student))""");
            s.execute("""
                CREATE TABLE IF NOT EXISTS editions(lesson VARCHAR(16) REFERENCES school(lesson), rev INT,
                  sid VARCHAR(16) REFERENCES attempts(sid), PRIMARY KEY(lesson,rev))""");
            s.execute("""
                CREATE TABLE IF NOT EXISTS overrides(lesson VARCHAR(16),rev INT,student VARCHAR(8),verdict VARCHAR(20) NOT NULL,
                  PRIMARY KEY(lesson,rev,student),FOREIGN KEY(lesson,rev) REFERENCES editions(lesson,rev))""");
            s.execute("""
                CREATE TABLE IF NOT EXISTS claims(cno BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                  lesson VARCHAR(16), rev INT, student VARCHAR(8) NOT NULL, result VARCHAR(16) NOT NULL DEFAULT 'OPEN',
                  FOREIGN KEY(lesson,rev) REFERENCES editions(lesson,rev))""");
            s.execute("""
                CREATE TABLE IF NOT EXISTS proposals(pno BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                  lesson VARCHAR(16),rev INT,kind VARCHAR(16) NOT NULL,target_id VARCHAR(32) NOT NULL,
                  maker VARCHAR(10) NOT NULL,done BOOLEAN NOT NULL DEFAULT FALSE,
                  FOREIGN KEY(lesson,rev) REFERENCES editions(lesson,rev))""");
            s.execute("""
                CREATE TABLE IF NOT EXISTS events(seq BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                  lesson VARCHAR(16) REFERENCES school(lesson),rev INT,actor VARCHAR(10),operation VARCHAR(80),
                  note VARCHAR(120) NOT NULL,moment TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP)""");
        }catch(SQLException e){db.close();throw e;}
        db.setAutoCommit(false);
    }
    @FunctionalInterface private interface Job<T>{T execute()throws SQLException;}
    private synchronized <T>T tx(Job<T> job)throws SQLException{
        try{T result=job.execute();db.commit();return result;}
        catch(SQLException|RuntimeException e){db.rollback();throw e;}
    }
    private PreparedStatement stmt(String sql,Object... args)throws SQLException{
        var p=db.prepareStatement(sql);
        for(int i=0;i<args.length;i++)p.setObject(i+1,args[i]);
        return p;
    }
    private void exec(String sql,Object... args)throws SQLException{
        try(var p=stmt(sql,args)){p.executeUpdate();}
    }
    private String one(String sql,Object... args)throws SQLException{
        try(var p=stmt(sql,args);var r=p.executeQuery()){return r.next()?r.getString(1):null;}
    }
    private int count(String sql,Object... args)throws SQLException{return Integer.parseInt(one(sql,args));}
    private int latest(String lesson)throws SQLException{
        return count("SELECT COALESCE(MAX(rev),0) FROM editions WHERE lesson=?",lesson);
    }
    private String courseOf(String lesson)throws SQLException{
        String course=one("SELECT course FROM school WHERE lesson=?",lesson);
        need(course!=null,"FORBIDDEN");return course;
    }
    private void log(String actor,String lesson,int rev,String action,String why)throws SQLException{
        reason(why);
        need(count("SELECT COUNT(*) FROM events WHERE lesson=?",lesson)<2048,"LIMIT");
        exec("INSERT INTO events(lesson,rev,actor,operation,note) VALUES(?,?,?,?,?)",lesson,rev,actor,action,why);
    }
    private record Snapshot(String sid,Map<String,Mark> people){}
    private Snapshot snapshot(String lesson,int v)throws SQLException{
        String sid=one("SELECT sid FROM editions WHERE lesson=? AND rev=?",lesson,v);
        need(sid!=null,"INPUT");
        Map<String,Mark> rows=facts(sid);
        try(var q=stmt("SELECT student,verdict FROM overrides WHERE lesson=? AND rev=?",lesson,v);var r=q.executeQuery()){
            while(r.next()){
                String id=r.getString(1);
                rows.put(id,new Mark(id,rows.get(id).at(),r.getString(2)));
            }
        }
        return new Snapshot(sid,rows);
    }
    private Map<String,Mark> facts(String sid)throws SQLException{
        Map<String,Mark> rows=new TreeMap<>();
        try(var q=stmt("SELECT student,stamp,verdict FROM facts WHERE sid=?",sid);var r=q.executeQuery()){
            while(r.next())rows.put(r.getString(1),new Mark(r.getString(1),r.getString(2),r.getString(3)));
        }
        return rows;
    }
    private void publish(String lesson,int v,Snapshot target)throws SQLException{
        need(v<=128,"LIMIT");
        var base=facts(target.sid);
        need(base.keySet().equals(target.people.keySet()),"ROSTER");
        exec("INSERT INTO editions VALUES(?,?,?)",lesson,v,target.sid);
        for(Mark m:target.people.values()){
            Mark old=base.get(m.student());
            need(old.at().equals(m.at()),"INPUT");
            if(!old.decision().equals(m.decision()))exec("INSERT INTO overrides VALUES(?,?,?,?)",lesson,v,m.student(),m.decision());
        }
    }
    private static void validMark(Mark mark){
        need(mark!=null&&id(mark.student)&&mark.at!=null&&mark.decision!=null,"INPUT");
        boolean has=!mark.at.isEmpty();
        if(has)need(mark.at.matches("(?:[01]\\d|2[0-3]):[0-5]\\d:[0-5]\\d\\.\\d{3}"),"INPUT");
        need(switch(mark.decision){
            case "DIRECT","VERIFIED","UNCHECKED" -> has;
            case "MANUAL","NO_RECORD" -> !has;
            case "ABSENT" -> true;
            default -> false;
        },"INPUT");
    }
    void capture(String actor,String course,String lesson,String sid,int expected,List<Mark> rows,String why)throws SQLException{
        tx(()->{
            owner(actor,course);reason(why);
            need(lesson.matches("[A-Z][A-Z0-9]{2,15}")&&sid.matches("[A-Z][A-Z0-9]{2,15}")&&rows!=null&&rows.size()<=150&&!rows.isEmpty(),"INPUT");
            need(one("SELECT sid FROM attempts WHERE sid=?",sid)==null,"DUPLICATE");
            var people=new TreeMap<String,Mark>();
            for(Mark m:rows){validMark(m);need(people.putIfAbsent(m.student,m)==null,"INPUT");}
            int v=latest(lesson);
            need(expected==v,"CONFLICT");
            if(v==0){
                need(count("SELECT COUNT(*) FROM school")<256,"LIMIT");
                exec("INSERT INTO school VALUES(?,?)",lesson,course);
            }else{
                need(course.equals(courseOf(lesson)),"FORBIDDEN");
                need(people.keySet().equals(snapshot(lesson,v).people.keySet()),"ROSTER");
            }
            need(count("SELECT COUNT(*) FROM attempts WHERE lesson=?",lesson)<16,"LIMIT");
            exec("INSERT INTO attempts VALUES(?,?)",sid,lesson);
            try(var ins=stmt("INSERT INTO facts VALUES(?,?,?,?)")){
                for(Mark m:people.values()){
                    ins.setString(1,sid);ins.setString(2,m.student);ins.setString(3,m.at);ins.setString(4,m.decision);ins.addBatch();
                }
                ins.executeBatch();
            }
            if(v==0)publish(lesson,1,new Snapshot(sid,people));
            log(actor,lesson,Math.max(1,v),(v==0?"INITIAL ":"STAGE ")+sid,why);
            return null;
        });
    }
    Result read(String actor,String lesson,int version,String student)throws SQLException{
        return tx(()->{
            String course=courseOf(lesson);
            if(!id(actor)||!actor.equals(student))owner(actor,course);
            var s=snapshot(lesson,version);
            need(s.people.containsKey(student),"FORBIDDEN");
            return new Result(s.sid,s.people.get(student));
        });
    }
    private int open(String lesson)throws SQLException{
        return count("SELECT COUNT(*) FROM claims WHERE lesson=? AND result='OPEN'",lesson);
    }
    private Stats summarize(String lesson)throws SQLException{
        int v=latest(lesson);
        var s=snapshot(lesson,v);
        int present=0,absent=0;
        for(var m:s.people.values()){
            switch(m.decision){
                case "VERIFIED","MANUAL","DIRECT" -> present++;
                case "ABSENT" -> absent++;
            }
        }
        int size=s.people.size();
        return new Stats(v,count("SELECT COUNT(*) FROM attempts WHERE lesson=?",lesson),size,
                open(lesson),present,absent,size-present-absent);
    }
    Stats stats(String actor,String lesson)throws SQLException{
        return tx(()->{owner(actor,courseOf(lesson));return summarize(lesson);});
    }
    Term term(String actor,String course)throws SQLException{
        return tx(()->{
            owner(actor,course);
            int days=0,rounds=0,rows=0,yes=0,no=0,unclear=0,claims=0;
            try(var q=stmt("SELECT lesson FROM school WHERE course=?",course);var r=q.executeQuery()){
                while(r.next()){
                    var s=summarize(r.getString(1));
                    days++;rounds+=s.rounds;rows+=s.size;yes+=s.present;no+=s.absent;
                    unclear+=s.undecided;claims+=s.open;
                }
            }
            return new Term(days,rounds,rows,yes,no,unclear,claims);
        });
    }


    long appeal(String actor,String lesson,int version,String why)throws SQLException{
        return tx(()->{
            need(id(actor),"FORBIDDEN");reason(why);courseOf(lesson);
            need(latest(lesson)==version,"CONFLICT");
            need(snapshot(lesson,version).people.containsKey(actor),"FORBIDDEN");
            need(count("SELECT COUNT(*) FROM claims WHERE lesson=? AND student=? AND result='OPEN'",lesson,actor)==0,"DUPLICATE");
            exec("INSERT INTO claims(lesson,rev,student) VALUES(?,?,?)",lesson,version,actor);
            long id=Long.parseLong(one("SELECT MAX(cno) FROM claims WHERE lesson=?",lesson));
            log(actor,lesson,version,"APPEAL "+id,why);return id;
        });
    }
    String outcome(String actor,long issue)throws SQLException{
        return tx(()->{
            String result=one("SELECT result FROM claims WHERE cno=? AND student=?",issue,actor);
            need(result!=null,"FORBIDDEN");return result;
        });
    }
    private record Request(String lesson,int v,String kind,String target,String maker){
        boolean wide(){return kind.equals("ROUND")||kind.equals("RESTORE");}
    }
    private Request pending(String reviewer,long id)throws SQLException{
        try(var q=stmt("SELECT * FROM proposals WHERE pno=?",id);var r=q.executeQuery()){
            need(r.next(),"FORBIDDEN");
            String lesson=r.getString("lesson"),maker=r.getString("maker");
            need(isReviewer(reviewer,courseOf(lesson))&&!reviewer.equals(maker),"FORBIDDEN");
            int v=r.getInt("rev");
            need(!r.getBoolean("done")&&latest(lesson)==v,"CONFLICT");
            return new Request(lesson,v,r.getString("kind"),r.getString("target_id"),maker);
        }
    }
    private Snapshot proposed(Request p)throws SQLException{
        String lesson=p.lesson;
        Snapshot old=snapshot(lesson,p.v);
        if(p.wide()){
            need(open(lesson)==0,"PENDING");
            if(p.kind.equals("ROUND")){
                need(lesson.equals(one("SELECT lesson FROM attempts WHERE sid=?",p.target)),"INPUT");
                need(count("SELECT COUNT(*) FROM editions WHERE sid=?",p.target)==0,"CONFLICT");
                return new Snapshot(p.target,facts(p.target));
            }
            need(p.target.matches("[1-9][0-9]{0,2}")&&Integer.parseInt(p.target)<p.v,"INPUT");
            return snapshot(lesson,Integer.parseInt(p.target));
        }
        need(Set.of("MANUAL","ABSENT","DIRECT","KEEP").contains(p.kind)
                &&p.target.matches("[1-9][0-9]{0,15}"),"INPUT");
        String student=one("SELECT student FROM claims WHERE lesson=? AND cno=? AND result='OPEN'",lesson,Long.parseLong(p.target));
        need(student!=null,"CONFLICT");
        if(p.kind.equals("KEEP"))return old;
        Mark current=old.people.get(student);
        need(!current.decision.equals(p.kind),"INPUT");
        var replacement=new Mark(student,current.at,p.kind);
        validMark(replacement);old.people.put(student,replacement);
        return old;
    }
    long propose(String actor,String lesson,int version,String kind,String target,String why)throws SQLException{
        return tx(()->{
            owner(actor,courseOf(lesson));reason(why);
            need(latest(lesson)==version,"CONFLICT");
            need(kind!=null&&target!=null&&target.length()<=16,"INPUT");
            proposed(new Request(lesson,version,kind,target,actor));
            exec("INSERT INTO proposals(lesson,rev,kind,target_id,maker) VALUES(?,?,?,?,?)",lesson,version,kind,target,actor);
            long id=Long.parseLong(one("SELECT MAX(pno) FROM proposals WHERE lesson=?",lesson));
            log(actor,lesson,version,"REQUEST "+id+" "+kind+" "+target,why);return id;
        });
    }
    Delta preview(String actor,long id)throws SQLException{
        return tx(()->{
            var p=pending(actor,id);var before=snapshot(p.lesson,p.v);var next=proposed(p);
            int changed=0,gained=0,lost=0;
            for(Mark m:before.people.values()){
                Mark n=next.people.get(m.student);
                if(!m.decision.equals(n.decision))changed++;
                if(!m.at.equals(n.at)){
                    if(m.at.isEmpty())gained++;else lost++;
                }
            }
            return new Delta(changed,gained,lost);
        });
    }
    void review(String actor,long id,boolean approve,String why)throws SQLException{
        tx(()->{
            Request p=pending(actor,id);reason(why);
            int v=p.v;
            if(approve){
                Snapshot next=proposed(p);
                if(!p.kind.equals("KEEP"))publish(p.lesson,++v,next);
                if(!p.wide())exec("UPDATE claims SET result=? WHERE cno=?",p.kind,Long.parseLong(p.target));
            }
            exec("UPDATE proposals SET done=TRUE WHERE pno=?",id);
            log(actor,p.lesson,v,(approve?"APPROVE ":"DECLINE ")+id,why);
            return null;
        });
    }
    List<String> events(String actor,String lesson)throws SQLException{
        return tx(()->{
            owner(actor,courseOf(lesson));var rows=new ArrayList<String>();
            rows.add("seq\tlesson\trevision\tactor\taction\tnote\ttime");
            try(var q=stmt("SELECT seq,lesson,rev,actor,operation,note,moment FROM events WHERE lesson=? ORDER BY seq",lesson);var r=q.executeQuery()){
                while(r.next())rows.add(String.join("\t",r.getString(1),r.getString(2),r.getString(3),r.getString(4),
                    r.getString(5),r.getString(6),r.getString(7)));
            }
            return List.copyOf(rows);
        });
    }
    @Override public synchronized void close()throws SQLException{db.close();}
}
