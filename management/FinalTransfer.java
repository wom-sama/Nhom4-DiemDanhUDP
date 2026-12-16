package ltm;

import java.sql.SQLException;
import java.util.*;
import static ltm.Reject.need;

/**
 * In-process lab adapter. The semester map is supplied by the test harness.
 * Only reads a FINAL export directly from Book. It accepts no client-provided row,
 * timestamp, CSV file, course, or actor. No HTTP route exposes this adapter.
 */
final class FinalTransfer {
    record Slot(String course,String lesson){}
    private final Auth owners,reviewers;
    private final Book source;
    private final ReviewBook published;
    private final Map<String,Slot> timetable;

    FinalTransfer(Auth owners,Auth reviewers,Book source,ReviewBook published,Map<String,Slot> timetable){
        need(owners!=reviewers,400);
        this.owners=owners;
        this.reviewers=reviewers;
        this.source=source;
        this.published=published;
        this.timetable=Map.copyOf(timetable);
    }
    void capture(String token,String sid,int expected)throws SQLException{
        var user=owners.require(token);
        var slot=timetable.get(sid);
        need(user.teacher()&&slot!=null&&slot.course().equals(user.course()),403);
        // The API rechecks ownership of this particular session and the FINAL state.
        String csv=source.handle(token,"GET","/sessions/"+sid+"/export",Map.of()).get("csv");
        var lines=csv.lines().toList();
        need(lines.size()>1&&lines.getFirst().equals("sid,student,recorded_at,decision,reason"),409);
        List<ReviewBook.Mark> marks=new ArrayList<>();
        for(String line:lines.subList(1,lines.size())){
            // The first four columns are unquoted by Book. Reasons may contain commas,
            // and stay in the immutable source rather than being copied into the summary.
            String[] f=line.split(",",5);
            need(f.length==5&&sid.equals(f[0]),409);
            marks.add(new ReviewBook.Mark(f[1],f[2],f[3]));
        }
        owners.require(token);
        published.capture(user.id(),slot.course(),slot.lesson(),sid,expected,marks,"Nhận từ sổ đã chốt");
    }
    void approve(String token,long proposal)throws SQLException{
        var rv=reviewers.require(token);
        need(ReviewBook.isReviewer(rv.id(),rv.course()),403);
        // The destination also enforces assignment for this proposal and verifies its version.
        published.review(rv.id(),proposal,true,"Đã đối chiếu nguồn trong phòng thử");
    }
}
