package ltm;

import java.sql.*;
import java.nio.file.*;
import java.util.*;
import static ltm.Demo.ensure;

/** Test-only, aggregate H2 counters. No packet content, tokens or statement arguments are logged. */
public final class RowScope {
    record Reads(long count,long rows,double millis){
        Reads since(Reads base){return new Reads(count-base.count,rows-base.rows,millis-base.millis);}
    }
    static Connection monitor(Path db,String secret)throws SQLException{
        Connection c=DriverManager.getConnection("jdbc:h2:file:"+db.toAbsolutePath()+";CIPHER=AES","lab",secret+" "+secret);
        try(Statement st=c.createStatement()){
            st.execute("SET QUERY_STATISTICS TRUE");
            return c;
        }catch(SQLException failure){c.close();throw failure;}
    }
    static Reads reads(Connection c)throws SQLException{
        try(Statement st=c.createStatement();ResultSet rs=st.executeQuery("""
            SELECT SUM(EXECUTION_COUNT),SUM(CUMULATIVE_ROW_COUNT),SUM(CUMULATIVE_EXECUTION_TIME)
            FROM INFORMATION_SCHEMA.QUERY_STATISTICS
            WHERE UPPER(SQL_STATEMENT) LIKE 'SELECT R.STUDENT,%'
              AND UPPER(SQL_STATEMENT) LIKE '%FROM ROSTER R LEFT JOIN RECEIPTS B%'
            """)){
            ensure(rs.next(),"query statistics unavailable");
            return new Reads(rs.getLong(1),rs.getLong(2),rs.getDouble(3));
        }
    }
    static void limit(Connection c,int expected,String name,Runnable op)throws SQLException{
        Reads before=reads(c);op.run();
        Reads actual=reads(c).since(before);
        System.out.println(name+" calls="+actual.count+" rows="+actual.rows+" expected="+expected);
        ensure(actual.count==(expected==0?0:1)&&actual.rows==expected,name+" must select exactly "+expected+" roster row(s)");
    }
    static void denied(int code,Runnable op){
        try{op.run();throw new AssertionError("expected "+code);}
        catch(Reject problem){ensure(problem.code==code,"wrong rejection");}
    }
    public static void main(String[] args)throws Exception{
        try(var lab=new Check.Lab();var stats=monitor(lab.folder.resolve("journal"),lab.secret)){
            lab.add("gv5",true,"S5");lab.add("gv6",true,"S5");
            lab.add("SV01",false,"S5");lab.add("SV02",false,"S5");lab.add("SV03",false,"S5");
            lab.create("SV01,SV02","FULL");
            var t=lab.ticket("SV01");
            long at=Check.recv(lab.book,t,Check.packet(t)).at;
            limit(stats,1,"me with receipt",()->{
                var r=lab.get("SV01","/me");
                ensure("SV01".equals(r.get("student"))&&Long.parseLong(r.get("at"))==at&&
                       "UNCHECKED".equals(r.get("decision")),"wrong personal receipt");
            });
            limit(stats,1,"me without receipt",()->{
                var r=lab.get("SV02","/me");
                ensure("SV02".equals(r.get("student"))&&"0".equals(r.get("at"))&&
                       "NO_RECORD".equals(r.get("decision")),"wrong personal fallback");
            });
            limit(stats,0,"student outside session",()->denied(403,()->lab.get("SV03","/me")));
            limit(stats,0,"user supplied identity",()->denied(400,()->lab.call("SV02","GET","/me","student","SV01")));
            limit(stats,0,"teacher cannot read /me",()->denied(403,()->lab.get("gv5","/me")));
            limit(stats,0,"student cannot read board",()->denied(403,()->lab.get("SV02","")));
            limit(stats,0,"other teacher",()->denied(403,()->lab.get("gv6","")));
            limit(stats,2,"owner board",()->ensure("1".equals(lab.get("gv5","").get("logged")),"owner board"));
            lab.post("gv5","/close");
            lab.post("gv5","/sample","headcount","2","size","1");
            limit(stats,1,"proof",()->lab.post("SV01","/proof"));
            limit(stats,1,"appeal",()->lab.post("SV02","/appeal"));
            String v=lab.get("gv5","").get("version");
            limit(stats,1,"single review",()->lab.post("gv5","/review","student","SV02","decision","MANUAL","pin","",
                       "version",v,"seen","yes","reason","Đã kiểm thẻ riêng"));
            var ver=lab.get("gv5","").get("version");
            String pin=lab.post("SV01","/proof").get("pin");
            limit(stats,1,"proof review",()->lab.post("gv5","/review","student","SV01","decision","VERIFIED","pin",pin,
                       "version",ver,"seen","yes","reason","Mã riêng đúng"));
            String last=lab.get("gv5","").get("version");
            limit(stats,2,"finalize",()->lab.post("gv5","/finalize","version",last,"confirm",lab.sid));
            limit(stats,2,"export",()->ensure(lab.get("gv5","/export").get("csv").lines().count()==3,"lost rows"));
            limit(stats,1,"own decision after FINAL",()->{
                var r=lab.get("SV02","/me");
                ensure("MANUAL".equals(r.get("decision"))&&"0".equals(r.get("at"))&&
                      "Đã kiểm thẻ riêng".equals(r.get("reason")),"wrong own decision");
            });
            lab.sid="SECOND";lab.create("SV02,SV01","SAMPLE");
            limit(stats,1,"second session",()->{
                var r=lab.get("SV01","/me");
                ensure("SECOND".equals(r.get("sid"))&&"0".equals(r.get("at"))&&
                    r.get("reason").isEmpty(),"leaked row between sessions");
            });
        }
        System.out.println("PASS 16 row-scope checks");
    }
}

