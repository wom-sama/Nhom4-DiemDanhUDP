package ltm;
import java.nio.file.*;
import java.util.*;
import static ltm.Check.*;

public final class LedgerTest {
    public static void main(String[] args)throws Exception{
        var t=new Time();
        Auth auth=new Auth(t);
        var kp=key();
        auth.provision("GV01",true,"S5",kp.getPublic());
        auth.provision("SV01",false,"S5",key().getPublic());
        String gv=auth.federated("GV01",auth.challenge("GV01"),kp.getPublic(),false,()->{});
        Path dir=Files.createTempDirectory("class-tests");
        try(var b=Book.classroom(dir.resolve("db"),UUID.randomUUID().toString(),auth,t)){
            var calendar=new Campus(auth,b,key().getPublic(),t);
            calendar.slot("LTM04","HK1","S5","GV01",t.now,600,"A301",null,List.of("SV01"));
            String path="/sessions/LTM04";
            var opened=calendar.call(gv,"POST","/campus/LTM04/open",Map.of("mode","CLASS"));
            check("two-role classroom can open from schedule",opened.get("state").equals("OPEN"));
            var board=calendar.call(gv,"GET",path,Map.of());
            check("explicit CLASS policy, without a headcount or a random sample","CLASS".equals(board.get("mode")));
            calendar.call(gv,"POST",path+"/close",Map.of());
            String ver=calendar.call(gv,"GET",path,Map.of()).get("version");
            expect("end of scan never marks absence",409,()->calendar.call(gv,"POST",path+"/finalize",Map.of("version",ver,"confirm","LTM04")));
            expect("cannot lower verification by selecting legacy sample",409,()->calendar.call(gv,"POST",path+"/sample",Map.of("headcount","0","size","0")));
        }finally{
            Files.deleteIfExists(dir.resolve("db.mv.db"));Files.deleteIfExists(dir);
        }
        System.out.println("PASS ledger "+count);
    }
}
