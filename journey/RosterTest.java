package ltm;

import java.util.*;
import static ltm.Check.*;
import static ltm.NetworkTest.*;

/** An approved addition must survive an unapproved change to the directory input. */
public final class RosterTest {
    public static void main(String[] args)throws Exception {
        try (var y=new Fixture()) {
            var gv=y.who(GV);
            var added=y.who(C);
            var other=y.who("SV04");
            y.start(FIRST);
            y.school.refresh(FIRST,List.of(A,B,C));
            check("unapproved student cannot open the roll",added.get("/campus/home").get("action").equals("EMPTY"));
            check("unapproved change cannot publish the active slot on a schedule",
                    added.post("/campus/schedule","term","HK1").get("slots").isEmpty());
            gv.post(R+"/apply","digest",gv.get(R+"/diff").get("digest"));
            check("approved student now has access",added.get("/campus/home").get("slots").equals(FIRST));
            y.school.refresh(FIRST,List.of(A,B));
            var d=gv.get(R+"/diff");
            check("removal is a proposal only",d.get("remove").equals(C));
            expect("the roster does not support deletion by refresh",409,()->gv.post(R+"/apply","digest",d.get("digest")));
            check("actual roll still holds the student",added.get(S+"/detail").get("sid").equals(FIRST));
            check("home reads the approved roll",added.get("/campus/home").get("slots").equals(FIRST));
            check("the schedule retains a confirmed lesson",added.post("/campus/schedule","term","HK1").get("slots").startsWith(FIRST+"|"));
            check("outside home remains empty",other.get("/campus/home").get("action").equals("EMPTY"));
            check("outside schedule remains empty",other.post("/campus/schedule","term","HK1").get("slots").isBlank());
            expect("different owner cannot open",403,()->y.who("gv6").get(S));
            var code=gv.get(S+"/project").get("code");
            var out=added.send(FIRST,added.post(S+"/admit","code",code));
            check("approved student can still submit",out.status.equals("RECORDED"));
            y.closeRound();
            var mode=gv.post(S+"/triage","headcount","1","trusted","no","version",gv.get(S).get("version"));
            gv.post(S+"/batch","version",mode.get("version"),"confirm",FIRST,"direct",C,
                    "absent",A+","+B,"manual","","reason","Checked all three IDs");
            gv.post(S+"/finalize","confirm",FIRST,"version",gv.get(S).get("version"));
            check("history retains method and time for added student",
                    added.post("/campus/history","term","HK1").get("rows").contains("CODE4|UDP|"+out.at+"|DIRECT"));
            check("outside history is empty",other.post("/campus/history","term","HK1").get("total").equals("0"));
            expect("other instructor cannot export",403,()->y.who("gv6").get(S+"/export"));
        }
        System.out.println("PASS roster "+count);
    }
}
