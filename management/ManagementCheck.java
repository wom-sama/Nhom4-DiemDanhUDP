package ltm;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static ltm.ReviewBook.*;

/** Only synthetic fixtures, already-authenticated test principals and closed rounds. */
public final class ManagementCheck {
    private static final List<String> checks=new ArrayList<>();
    private static final List<String> trail=new ArrayList<>(List.of("course,lesson,edit,source_sid,student,recorded_at,decision"));
    private static void ok(boolean value,String name){
        if(!value)throw new AssertionError(name);
        checks.add("OK "+(checks.size()+1)+" "+name);
    }
    interface Task {void run() throws Exception;}
    private static void reject(String code,String name,Task action) throws Exception {
        try {action.run();}catch(Rule e){ok(code.equals(e.getMessage()),name+" ("+e.getMessage()+")");return;}
        throw new AssertionError("unexpected success: "+name);
    }
    private static List<Mark> marks(int n,boolean second){
        var people=new ArrayList<Mark>();
        for(int i=1;i<=n;i++){
            String id=String.format(Locale.ROOT,"SV%02d",i);
            boolean absent=(i==8||second&&i==7);
            String at=absent?"":(second?"09:20:14.000":"08:09:59.000");
            people.add(new Mark(id,at,absent?"ABSENT":"VERIFIED"));
        }
        return people;
    }
    private static void readState(ReviewBook b,String course,String day,String teacher,int edit,String source,String d7,String d8) throws Exception {
        for(String id:List.of("SV07","SV08")){
            var row=b.read(teacher,day,edit,id);
            String expected=id.equals("SV07")?d7:d8;
            ok(row.source().equals(source)&&row.mark().decision().equals(expected)
                &&row.mark().at().equals(expected.equals("VERIFIED")?"08:09:59.000":""),course+" v"+edit+" "+id+" "+expected+" | unmodified UDP time");
            trail.add(String.join(",",course,day,edit+"",source,id,row.mark().at(),row.mark().decision()));
        }
    }
    private static void exercise(int n,Path path,String password) throws Exception {
        String group=n==40?"5":"6",course="S"+group,teacher="gv"+group,reviewer="rv"+group;
        String other=n==40?"gv6":"gv5",foreign=n==40?"rv6":"rv5";
        String day=n==40?"B06":"B16",a=n==40?"DD61":"DD161",d=n==40?"DD62":"DD162";
        try(var b=new ReviewBook(path,password)){
            reject("FORBIDDEN","another class cannot publish",()->b.capture(other,course,day,a,0,marks(n,false),"Đợt đầu"));
            reject("FORBIDDEN","student cannot publish",()->b.capture("SV01",course,day,a,0,marks(n,false),"Đợt đầu"));
            List<Mark> duplicate=marks(n,false);duplicate.set(1,duplicate.get(0));
            reject("INPUT","duplicate on roster rejected",()->b.capture(teacher,course,day,a,0,duplicate,"Đợt đầu"));
            var fake=marks(n,false);fake.set(0,new Mark("SV01","08:09:59.000","MANUAL"));
            reject("INPUT","manual cannot invent a UDP time",()->b.capture(teacher,course,day,a,0,fake,"Đợt đầu"));
            b.capture(teacher,course,day,a,0,marks(n,false),"Đợt đầu");
            ok(b.stats(teacher,day).equals(new Stats(1,1,n,0,n-1,1,0)),course+" initial counters");
            reject("DUPLICATE","duplicate round ID rejected",()->b.capture(teacher,course,day,a,1,marks(n,false),"Lặp"));
            reject("FORBIDDEN","cross-class read",()->b.read(other,day,1,"SV07"));
            reject("FORBIDDEN","student can only read self",()->b.read("SV08",day,1,"SV07"));
            reject("FORBIDDEN","student cannot see dashboard",()->b.stats("SV07",day));
            reject("FORBIDDEN","reviewer cannot export roster",()->b.stats(reviewer,day));
            reject("FORBIDDEN","reviewer cannot read without assigned proposal",()->b.read(reviewer,day,1,"SV07"));
            reject("ROSTER","redo cannot silently drop students",()->b.capture(teacher,course,day,d,1,marks(n-1,true),"Thử lại"));
            b.capture(teacher,course,day,d,1,marks(n,true),"Đợt thứ hai");
            ok(b.stats(teacher,day).version()==1 && b.stats(teacher,day).rounds()==2,"staging another round leaves the active edition untouched");
            readState(b,course,day,teacher,1,a,"VERIFIED","ABSENT");
            reject("REASON","empty reason",()->b.propose(teacher,day,1,"ROUND",d," "));
            long declined=b.propose(teacher,day,1,"ROUND",d,"Cần kiểm lại đợt");
            reject("FORBIDDEN","owner cannot approve",()->b.review(teacher,declined,true,"Đồng ý"));
            reject("FORBIDDEN","unassigned reviewer",()->b.review(foreign,declined,true,"Đồng ý"));
            b.review(reviewer,declined,false,"Chưa đối chiếu");
            ok(b.stats(teacher,day).version()==1,"decline preserves previous result");
            long p=b.propose(teacher,day,1,"ROUND",d,"Chọn đợt hai");
            var preview=b.preview(reviewer,p);
            ok(preview.equals(new Delta(1,0,n-1)),course+" preview difference, missing/changed time and decisions are distinct");
            reject("FORBIDDEN","wrong reviewer cannot read diff",()->b.preview(foreign,p));
            b.review(reviewer,p,true,"Đã xem thay đổi");
            reject("CONFLICT","repeating approval has no effect",()->b.review(reviewer,p,true,"Thử lại"));
            readState(b,course,day,teacher,2,d,"ABSENT","ABSENT");
            reject("CONFLICT","stale version cannot undo",()->b.propose(teacher,day,1,"RESTORE","1","Đang xem dữ liệu cũ"));
            reject("INPUT","unknown future edition",()->b.propose(teacher,day,2,"RESTORE","8","Thử bản lạ"));
            long restore=b.propose(teacher,day,2,"RESTORE","1","Khôi phục đợt đầu sau đối chiếu");
            var duplicateDecision=Executors.newFixedThreadPool(2);
            try(duplicateDecision){
                Callable<String> vote=()->{try{b.review(reviewer,restore,true,"Đã kiểm lại");return "OK";}catch(Rule e){return e.getMessage();}};
                var a1=duplicateDecision.submit(vote);var a2=duplicateDecision.submit(vote);
                var result=List.of(a1.get(5,TimeUnit.SECONDS),a2.get(5,TimeUnit.SECONDS));
                ok(result.contains("OK")&&result.contains("CONFLICT"),"concurrent approvals create one new edition");
            }
            readState(b,course,day,teacher,3,a,"VERIFIED","ABSENT");
            ok(b.read("SV07",day,3,"SV07").mark().equals(b.read("SV07",day,1,"SV07").mark()),"student sees restored record");
            reject("FORBIDDEN","non-member cannot appeal",()->b.appeal("SV999",day,3,"Nhầm danh sách"));
            reject("CONFLICT","appeal must use current edition",()->b.appeal("SV08",day,2,"Xin xem lại"));
            long late=b.propose(teacher,day,3,"RESTORE","2","Dữ liệu và hồ sơ có thể thay đổi");
            long issue=b.appeal("SV08",day,3,"Có mặt tại lớp, cần kiểm tra lại");
            reject("DUPLICATE","open issue cannot be duplicated",()->b.appeal("SV08",day,3,"Chưa nhận phản hồi"));
            ok(b.stats(teacher,day).open()==1,"dashboard counts one open case");
            reject("PENDING","an outstanding appeal blocks changing the whole round",()->b.review(reviewer,late,true,"Xem xét"));
            reject("FORBIDDEN","student cannot propose a verdict",()->b.propose("SV08",day,3,"MANUAL",""+issue,"Thay đổi"));
            reject("INPUT","no receipt for a direct decision",()->b.propose(teacher,day,3,"DIRECT",""+issue,"Đối chiếu thẻ"));
            long fix=b.propose(teacher,day,3,"MANUAL",""+issue,"Đã kiểm tra trực tiếp tại lớp");
            ok(b.preview(reviewer,fix).equals(new Delta(1,0,0)),"one verdict changes and no UDP time changes");
            b.review(reviewer,fix,true,"Đủ thông tin xác minh");
            reject("CONFLICT","old proposal invalidated by correction",()->b.review(reviewer,late,true,"Đã xem"));
            readState(b,course,day,teacher,4,a,"VERIFIED","MANUAL");
            ok(b.stats(teacher,day).equals(new Stats(4,2,n,0,n,0,0)),course+" two rounds count once after adjudication");
            ok(b.outcome("SV08",issue).equals("MANUAL"),"student sees own response");
            reject("FORBIDDEN","other student's reply remains private",()->b.outcome("SV07",issue));
            long again=b.appeal("SV07",day,4,"Kiểm tra lại lần nữa");
            b.review(reviewer,b.propose(teacher,day,4,"KEEP",""+again,"Không thay đổi"),true,"Đã đối chiếu");
            ok(b.outcome("SV07",again).equals("KEEP")&&b.stats(teacher,day).version()==4,"reasoned closure without changing result");
            ok(b.events(teacher,day).size()>=10,"audit available to owner");
            reject("FORBIDDEN","student cannot inspect class audit",()->b.events("SV08",day));
        }
        try(var b=new ReviewBook(path,password)){
            var after=b.stats(teacher,day);
            ok(after.version()==4 && after.present()==n && after.rounds()==2 && after.open()==0,course+" H2 reopened, same current edition");
            ok(b.read("SV07",day,2,"SV07").mark().decision().equals("ABSENT") &&
               b.read("SV08",day,4,"SV08").mark().at().isEmpty(),course+" originals and correction survive close/reopen");
        }
    }

    public static void main(String[] args) throws Exception {
        Path dir=Files.createTempDirectory("ltm-versions-");
        try{
            String password=UUID.randomUUID().toString();
            Path db=dir.resolve("editions");
            ok(ReviewBook.parseQR("LTM2|LTM04|482106","LTM04").equals("482106"),"QR carries only session and classroom code");
            reject("INPUT","QR with web link refused",()->ReviewBook.parseQR("https://example.org/","LTM04"));
            reject("INPUT","QR for another session",()->ReviewBook.parseQR("LTM2|LTM05|482106","LTM04"));
            var update=ReviewBook.diff(Set.of("SV01","SV02"),"student\r\nSV02\r\nSV03\r\n");
            ok(update.added().equals(Set.of("SV03"))&&update.removed().equals(Set.of("SV01")),"roster preview computes two directions");
            reject("INPUT","duplicate import",()->ReviewBook.diff(Set.of(),"student\nSV01\nSV01"));
            reject("INPUT","invalid import",()->ReviewBook.diff(Set.of(),"student\n=SV01"));
            exercise(40,db,password);
            exercise(100,db,password);
            try(var b=new ReviewBook(db,password)){
                ok(b.stats("gv5","B06").size()==40&&b.stats("gv6","B16").size()==100,"classes remain separate");
                reject("FORBIDDEN","cross-class restore denied",()->b.propose("gv5","B16",4,"RESTORE","2","Khác lớp"));
                reject("FORBIDDEN","nonmember same user name on other course",()->b.read("SV70","B06",4,"SV70"));
                var mixed=List.of(new Mark("SV07","08:09:59.000","UNCHECKED"),new Mark("SV08","","NO_RECORD"));
                b.capture("gv5","S5","B07","DD71",0,mixed,"Buổi tiếp theo");
                ok(b.stats("gv5","B07").equals(new Stats(1,1,2,0,0,0,2)),"unresolved records do not count as present or absent");
                ok(b.term("gv5","S5").equals(new Term(2,3,42,40,0,2,0)),"term overview counts each effective lesson once");
                ok(b.term("gv6","S6").equals(new Term(1,2,100,100,0,0,0)),"other term remains unchanged");
                reject("FORBIDDEN","unassigned term denied",()->b.term("gv6","S5"));
                var fullSize=marks(150,false);
                b.capture("gv6","S6","B17","DD171",0,fullSize,"Lớp thử 150 người");
                ok(b.stats("gv6","B17").size()==150,"can preserve a full 150-seat pilot");
                reject("INPUT","reject 151 rows",()->b.capture("gv6","S6","B18","DD181",0,marks(151,false),"Kiểm giới hạn"));
                var roster=new StringBuilder("student\n");
                for(var m:fullSize)roster.append(m.student()).append('\n');
                ok(ReviewBook.diff(Set.of(),roster.toString()).added().size()==150,"150-row roster diff");
                reject("INPUT","reject unapproved course decision",()->b.propose("gv5","B07",1,"ROUND","DD171","Sai lớp"));
                ok(b.read("SV150","B17",1,"SV150").mark().decision().equals("VERIFIED"),"last authentic pilot student in scope");
                reject("FORBIDDEN","no history for nonmember",()->b.read("SV150","B06",1,"SV150"));
                Files.createDirectories(Path.of("management"));
                Files.write(Path.of("management/B06-audit.tsv"),b.events("gv5","B06"));
            }
            Files.write(Path.of("management/trace.csv"),trail);
            checks.add("PASS "+checks.size()+" management");
            Files.write(Path.of("management/checks.txt"),checks);
            System.out.println(checks.getLast());
        }finally{
            try(var list=Files.list(dir)){for(Path f:list.toList())Files.delete(f);}
            Files.delete(dir);
        }
    }
}
