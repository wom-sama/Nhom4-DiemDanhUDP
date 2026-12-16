package ltm;

import java.io.*;
import java.util.*;
import java.time.*;
import static ltm.Check.*;
import static ltm.ClassFixture.GV;
import static ltm.OnlineTest.*;

/**
 * Re-run the fixed roster and truth labels. Only the scorer knows attendance.
 * Which keystore operation can be performed is a scenario input, not an observed frequency.
 */
public final class EvidenceTest {
    static void historical(PrintWriter out)throws Exception{
        int total=0,withheld=0,wrongAccepted=0;
        try(var f=new ClassFixture(150,true)){
            for(var c:ReplayTest.read()){
                String sid=c.sid();
                f.t.now=ReplayTest.BASE+Duration.between(LocalTime.of(8,0),LocalTime.parse(c.rows().getFirst().time())).toMillis();
                boolean remote=c.kind().equals("RELAY_VISITOR");
                var roster=c.rows().stream().map(ReplayTest.Old::id).toList();
                var qr=f.open(sid,roster);
                for(var row:c.rows()){
                    if(!row.delivered())throw new AssertionError("fixture");
                    f.record(row.id(),sid,qr);
                    if(row.present()||remote)sign(f,row.id(),sid);
                }
                close(f,sid);
                var stats=f.get(GV,sid,"exceptions");
                int signed=Integer.parseInt(stats.get("signedCount"));
                var review=ReplayTest.queue(f,sid);
                // The experiment stops before manual intervention if a signature is missing.
                if(review.isEmpty())finalizeWith(f,sid,signed);
                else expect("missing confirmation prevents approval "+sid,409,()->finalizeWith(f,sid,signed));
                var snapshot=ReplayTest.snapshot(f,sid);
                int wrong=0,pending=0,heldPresent=0;
                for(var row:c.rows()){
                    var real=snapshot.get(row.id());
                    if(!row.time().equals(real[2]))throw new AssertionError("changed receipt");
                    if(row.present()&&review.contains(row.id()))heldPresent++;
                    if(!row.present()&&real[3].equals("ACCEPTED"))wrong++;
                    if(!row.present()&&review.contains(row.id()))pending++;
                }
                check("report boundary, not identity, "+sid,snapshot.size()==c.n()&&heldPresent==0&&
                    wrong==(remote?1:0)&&pending==(remote?0:1));
                total+=c.n();withheld+=pending;wrongAccepted+=wrong;
                out.printf("%s,%s,%d,%d,%d,%s,%d,%d,%d%n",sid,c.kind(),c.n(),signed,review.size(),
                        stats.get("reviewIds").isEmpty()?"0":"1",wrong,pending,heldPresent);
            }
        }
        check("all 794 entries, 4 unresolved loans, 4 false approvals if all signatures accepted",
            total==794&&withheld==4&&wrongAccepted==4);
    }
    static void room(PrintWriter out,int missing,int unsigned,boolean appeal)throws Exception{
        int n=100;
        try(var f=new ClassFixture(n,true)){
            var ids=new ArrayList<String>();
            for(int i=1;i<=n;i++)ids.add("SV"+i);
            String sid="DAY";
            String qr=f.open(sid,ids);
            for(int i=0;i<n-missing;i++){
                f.record(ids.get(i),sid,qr);
                if(i<n-missing-unsigned)sign(f,ids.get(i),sid);
            }
            close(f,sid);
            if(appeal)f.post(ids.getFirst(),sid,"appeal",Map.of());
            var q=f.get(GV,sid,"exceptions");
            int personal=q.get("reviewIds").isEmpty()?0:q.get("reviewIds").split(",").length;
            int good=n-missing-unsigned-(appeal?1:0);
            check("separate cases in a class of 100",q.get("missingCount").equals(""+missing)&&
              q.get("waitingCount").equals(""+unsigned)&&q.get("signedCount").equals(""+good)
              &&personal==(appeal?1:0)&&f.get(GV,sid,"summary").get("absent").equals("0"));
            if(appeal)f.decide(sid,"SV1","DIRECT","Instructor checked this student");
            int resumed=0;
            if(unsigned>0){
                f.teach(sid,"retry",Map.of("version",f.version(sid)));
                f.t.now+=2500;
                for(int i=n-missing-unsigned;i<n-missing;i++){
                    if(!sign(f,ids.get(i),sid).equals("SIGNED"))throw new AssertionError();
                    resumed++;
                }
            }
            int expected=good+resumed;
            if(missing>0)expect("defer an outage, no invented attendance",409,()->finalizeWith(f,sid,expected));
            else finalizeWith(f,sid,good+resumed);
            var board=f.get(GV,sid,"summary");
            check("all unresolved cases remain visible",board.get("pending").equals(""+missing)&&
                board.get("absent").equals("0")&&board.get("state").equals(missing>0?"REVIEW":"FINAL"));
            out.printf("%d,%d,%d,%d,%d,%d,%d,%s%n",n,good,personal,unsigned,missing,resumed,personal,board.get("state"));
        }
    }
    public static void main(String[] args)throws Exception{
        try(var out=new PrintWriter("online-replay.csv","UTF-8")){
            out.println("session,scenario,rows,signed,unresolved,individual,false_approval,loan_unresolved,present_held");
            historical(out);
        }
        try(var out=new PrintWriter("online-class.csv","UTF-8")){
            out.println("size,signed,flagged,waiting,missing,recovered,direct_review,state");
            room(out,0,0,false);
            room(out,0,0,true);
            room(out,0,32,false);
            room(out,0,100,false);
            room(out,1,0,false);
            room(out,100,0,false);
        }
        System.out.println("PASS evidence "+count);
    }
}
