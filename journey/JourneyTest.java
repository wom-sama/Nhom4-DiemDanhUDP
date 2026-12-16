package ltm;

import java.nio.file.*;
import java.util.*;
import static ltm.Check.*;

/** Expectations belong to the test, independently of the server's decisions. */
public final class JourneyTest {
    static final String MISS="SV106", AWAY="SV107";
    enum Case {
        TWO_ERRORS(5,102), LATE_APPEAL(6,101), UNTRUSTED(107,0), CARD_REQUIRED(5,102);
        final int inspected,supported;
        Case(int inspected,int supported){this.inspected=inspected;this.supported=supported;}
        String sid(){return "J40"+(ordinal()+1);}
    }
    static void audit(Case c,String csv,Map<String,String> summary) throws Exception {
        var seen=new HashSet<String>();
        int positive=0,partial=0;
        for(var line:csv.split("\r\n")){
            if(line.startsWith("sid,"))continue;
            var v=line.split(",",5);String id=v[1],result=v[3];
            if(!c.sid().equals(v[0])||!seen.add(id))throw new AssertionError("duplicate or wrong lesson");
            if(id.equals(AWAY)){
                if(!result.equals("ABSENT")||v[2].isBlank())throw new AssertionError("lost incorrect receipt");
            }else if(id.equals(MISS)){
                if(!result.equals("MANUAL")||!v[2].isBlank())throw new AssertionError("invented a timestamp");
                positive++;
            }else {
                if(v[2].isBlank())throw new AssertionError("missing receipt");
                switch(result){
                    case "DIRECT" -> positive++;
                    case "SUPPORTED" -> partial++;
                    default -> throw new AssertionError("unexpected result "+result);
                }
            }
        }
        check(c+" every ID occurs once",seen.size()==107&&seen.containsAll(Journey.ids()));
        check(c+" direct or manual, supported, absent",positive+1==c.inspected&&partial==c.supported&&
                Integer.parseInt(summary.get("present"))==positive&&Integer.parseInt(summary.get("supported"))==partial&&
                summary.get("absent").equals("1")&&summary.get("pending").equals("0"));
        check(c+" no downgrade of the inspection rule",summary.get("mode").equals(c==Case.UNTRUSTED?"FULL":"ASSISTED"));
        check(c+" durable final result",summary.get("state").equals("FINAL")&&summary.get("total").equals("107")&&
                summary.get("room").equals("106")&&summary.get("received").equals("106"));
        Files.writeString(Path.of(c.sid()+".csv"),csv);
    }
    public static void main(String[] args)throws Exception{
        try(var lab=new Lab();var room=new Room("A301")){
            Journey j=new Journey(lab,room);
            j.run();
            j.reopen();
        }
        System.out.println("PASS journey "+count);
    }
}
