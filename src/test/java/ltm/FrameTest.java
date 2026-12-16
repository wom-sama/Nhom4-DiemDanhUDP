package ltm;

import java.io.PrintWriter;
import java.util.*;
import static ltm.Check.*;
import static ltm.RoutesTest.signIn;

/**
 * Counter-experiment only. Same Java endpoints and sockets. Exchange two display
 * values for a ticket. A single screenshot and a live relay are different inputs.
 */
public final class FrameTest {
    private static Map<String,String> enter(Client c,Map<String,String> display,boolean digits)throws Exception{
        return digits?c.post("/admit","code",display.get("code")):
            c.post("/admit","qr",Projection.roundtrip(display));
    }
    private static boolean waiting(Map<String,String> x){
        return "NEXT_FRAME".equals(x.get("state"))&&!x.containsKey("tid")&&!x.containsKey("up");
    }
    private static void completed(ClassFixture f,Client c,String id,Map<String,String> grant){
        String sid=grant.get("sid");
        var ack=c.send(sid,grant);
        var p=c.post("/sessions/"+sid+"/probe");
        var proof=f.signUse(id,p);
        var answer=c.confirmUse(sid,ack.at,proof);
        if(ack.at<1||!"SIGNED".equals(answer.get("decision")))throw new AssertionError(id);
    }
    public static void main(String[] args)throws Exception{
        try(var f=new ClassFixture(0,JoinCodes.paired());
            var host=new Host(f.book,f.auth,f.dir,f.api,4096,true);
            var results=new PrintWriter("frames.csv","UTF-8")){
            var teacher=signIn(f,host,"Teacher",host.port());
            var camera=signIn(f,host,"Camera",host.port());
            var photo=signIn(f,host,"Photo",host.port());
            var stream=signIn(f,host,"Stream",host.port());
            var numbers=signIn(f,host,"Digits",host.port());
            var slow=signIn(f,host,"Slow",host.port());
            var sid="LAB";var prefix="/sessions/"+sid;
            f.api.schedule(sid,"TERM","S5","Teacher",f.t.now,120,"A301",
                    List.of("Camera","Photo","Stream","Digits","Slow"));
            teacher.post("/campus/"+sid+"/open");
            var a=teacher.get(prefix+"/project");
            check("first image is never sufficient",waiting(enter(photo,a,false))&&waiting(enter(stream,a,false))
                    &&waiting(enter(camera,a,false))&&waiting(enter(slow,a,false))&&waiting(enter(numbers,a,true)));
            check("repeated image or second representation is not a second time step",
                waiting(enter(photo,a,false))&&waiting(enter(numbers,a,false)));
            expect("sid path cannot skip moving display",404,()->photo.post(prefix+"/admit","qr",a.get("qr")));
            f.t.now+=3000;
            var b=teacher.get(prefix+"/project");
            expect("stale screenshot refused",403,()->photo.post("/admit","qr",a.get("qr")));
            completed(f,camera,"Camera",enter(camera,b,false));
            completed(f,stream,"Stream",enter(stream,b,false));
            completed(f,numbers,"Digits",enter(numbers,b,true));
            check("live relay and camera produce identical records",
                    camera.get(prefix+"/detail").equals(stream.get(prefix+"/detail")));
            f.t.now+=3000;
            var third=teacher.get(prefix+"/project");
            check("legitimate user who misses a frame must restart",waiting(enter(slow,third,false)));
            check("one photo never yielded a check-in",photo.get(prefix+"/me").get("at").equals("0"));
            check("three signatures and two missing, no automatic absence",
                teacher.get(prefix+"/summary").get("signed").equals("3")&&teacher.get(prefix+"/exceptions").get("missingCount").equals("2"));
            results.println("input,first_frame,second_frame,third_frame,result");
            results.println("camera,yes,yes,no,SIGNED");
            results.println("single_photo,yes,no,no,NO_RECORD");
            results.println("live_forward,yes,yes,no,SIGNED");
            results.println("digit_pair,yes,yes,no,SIGNED");
            results.println("missed_frame,yes,no,yes,NEXT_FRAME");
        }
        System.out.println("PASS frames "+count);
    }
}
