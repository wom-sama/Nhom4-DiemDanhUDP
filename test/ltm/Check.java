package ltm;

import java.util.*;
import java.util.concurrent.*;

public final class Check {
    static int count;
    static void check(String what,boolean correct) {
        if(!correct) throw new AssertionError("FAIL "+what);
        System.out.printf("OK %02d  %s%n",++count,what);
    }
    static void wireCases() throws Exception {
        byte[] key=Wire.random(32), down=Wire.random(32), ticket=Wire.random(16), request=Wire.random(16);
        byte[] q=Wire.seal(key,ticket,request,0,0);
        check("UDP 62 bytes / v2 / CHECKIN", q.length==62 && q[0]==2 && q[1]==1);
        check("authenticated round trip, request ID confidential",
                Arrays.equals(Wire.open(key,q,1).rid,request) && !Arrays.equals(request,Arrays.copyOfRange(q,30,46)));
        byte[] a=Wire.seal(down,ticket,request,2,1797210599000L);
        Wire.Msg m=Wire.open(down,a,2);
        check("71-byte authenticated-and-encrypted ACK preserves epoch milliseconds",a.length==71 && m!=null &&
                m.status==2 && m.at==1797210599000L && Arrays.equals(m.rid,request) && Arrays.equals(m.tid,ticket));
        for(int i=0;i<a.length;i++){
            byte[] changed=a.clone(); changed[i]^=1;
            if(Wire.open(down,changed,2)!=null) throw new AssertionError("modified ACK byte "+i);
        }
        check("all single-byte alterations rejected; key and direction bound",
                Wire.open(key,a,2)==null && Wire.open(down,a,1)==null && Wire.open(down,q,1)==null);
        check("short, oversized and malformed frames rejected",
                Wire.open(key,new byte[0],1)==null && Wire.open(key,Arrays.copyOf(q,61),1)==null
                &&Wire.open(key,Arrays.copyOf(q,63),1)==null);
        check("status and timestamp must agree",Wire.open(down,Wire.seal(down,ticket,request,3,1),2)==null
               && Wire.open(down,Wire.seal(down,ticket,request,1,0),2)==null);
    }
    static void expect(String name,int status,Runnable run) {
        try {run.run();} catch(Reject e) {check(name,status==e.code);return;}
        throw new AssertionError("no refusal: "+name);
    }
    static class Time implements java.util.function.LongSupplier {
        volatile long now=1797210000000L;
        public long getAsLong(){return now;}
    }
    static java.security.KeyPair key() throws Exception {
        var g=java.security.KeyPairGenerator.getInstance("EC");
        g.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));
        return g.generateKeyPair();
    }
    static String signed(java.security.PrivateKey k,String id,String nonce) throws Exception {
        var s=java.security.Signature.getInstance("SHA256withECDSA");
        s.initSign(k);s.update(("LTM2\n"+id+"\n"+nonce).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(s.sign());
    }
    static void identity() throws Exception {
        Time t=new Time();Auth auth=new Auth(t);
        var k=key();String pass=UUID.randomUUID().toString();
        auth.enroll("SV01",false,"S5",pass,k.getPublic());
        String n=auth.challenge("SV01"), sig=signed(k.getPrivate(),"SV01",n);
        String token=auth.login("SV01",pass,n,sig);
        check("password and registered-device challenge map to a student",
             token!=null && auth.require(token).id().equals("SV01") && !auth.require(token).teacher());
        expect("one-use challenge",401,()->auth.login("SV01",pass,n,sig));
        String n2=auth.challenge("SV01"), bad=signed(key().getPrivate(),"SV01",n2);
        expect("unregistered device",401,()->auth.login("SV01",pass,n2,bad));
        String n3=auth.challenge("SV01"), good=signed(k.getPrivate(),"SV01",n3);
        expect("wrong password",401,()->auth.login("SV01","no",n3,good));
        String n4=auth.challenge("SV01"), late=signed(k.getPrivate(),"SV01",n4);
        t.now+=60000;
        expect("expired challenge",401,()->auth.login("SV01",pass,n4,late));
        for(int i=0;i<4;i++)try {auth.login("SV01","no","no","no");}catch(Reject ignored){}
        expect("rate limit per account",429,()->auth.login("SV01","no","no","no"));
        t.now+=60001;
        String n5=auth.challenge("SV01");
        String newToken=auth.login("SV01",pass,n5,signed(k.getPrivate(),"SV01",n5));
        expect("new login revokes old access",401,()->auth.require(token));
        auth.logout(newToken);
        expect("logout revokes session",401,()->auth.require(newToken));
        String n6=auth.challenge("SV01");
        String active=auth.login("SV01",pass,n6,signed(k.getPrivate(),"SV01",n6));
        t.now+=900000;
        expect("15-minute session expiry",401,()->auth.require(active));
    }
    static final class Lab implements AutoCloseable {
        final Time t=new Time();
        final Auth auth=new Auth(t);
        final java.nio.file.Path folder=java.nio.file.Files.createTempDirectory("ltm5-");
        final String secret=UUID.randomUUID().toString();
        final Map<String,String> tokens=new HashMap<>();
        final Map<String,java.security.KeyPair> pairs=new HashMap<>();
        final Map<String,String> passwords=new HashMap<>();
        Book book;
        String sid="LTM04";
        Lab() throws Exception {reopen();}
        void add(String id,boolean teacher,String course)throws Exception{
            var k=key();
            String p=UUID.randomUUID().toString();
            auth.enroll(id,teacher,course,p,k.getPublic());
            passwords.put(id,p);
            pairs.put(id,k);
            login(id);
        }
        void login(String id)throws Exception{
            String n=auth.challenge(id);
            tokens.put(id,auth.login(id,passwords.get(id),n,signed(pairs.get(id).getPrivate(),id,n)));
        }
        void reopen() throws Exception{
            if(book!=null)book.close();
            book=new Book(folder.resolve("journal"),secret,auth,t);
        }
        Map<String,String> call(String who,String method,String tail,String... args) {
            Map<String,String> x=new LinkedHashMap<>();
            for(int i=0;i<args.length;i+=2)x.put(args[i],args[i+1]);
            if((tail.equals("/review")||tail.equals("/recount"))&&!x.isEmpty()&&!x.containsKey("version"))
                x.put("version",get(who,"").get("version"));
            return book.handle(tokens.get(who),method,tail.equals("#")?"/sessions":"/sessions/"+sid+tail,x);
        }
        Map<String,String> get(String who,String tail){return call(who,"GET",tail);}
        Map<String,String> post(String who,String tail,String... args){return call(who,"POST",tail,args);}
        void create(String roster,String mode){post("gv5","#","sid",sid,"students",roster,"mode",mode,"seconds","600");}
        Map<String,String> ticket(String who){return post(who,"/tickets","code",get("gv5","/code").get("code"));}
        public void close()throws Exception{
            book.close();
            try(var stream=java.nio.file.Files.list(folder)){
                for(var f:stream.toList())java.nio.file.Files.delete(f);
            }
            java.nio.file.Files.delete(folder);
        }
    }
    static byte[] bytes(Map<String,String> ticket,String k){return Base64.getUrlDecoder().decode(ticket.get(k));}
    static byte[] packet(Map<String,String> ticket){return Wire.seal(bytes(ticket,"up"),bytes(ticket,"tid"),Wire.random(16),0,0);}
    static Wire.Msg recv(Book book,Map<String,String> t,byte[] packet) {
        byte[] resp=book.udp(packet);
        if(resp==null)throw new AssertionError("missing response");
        return Wire.open(bytes(t,"down"),resp,2);
    }
    static void bookCases() throws Exception {
        try(Lab l=new Lab()){
            l.add("gv5",true,"S5"); l.add("gv6",true,"S6");
            l.add("SV01",false,"S5");l.add("SV02",false,"S5");l.add("SV03",false,"S6");
            expect("reject duplicate roster before insertion",400,()->l.create("SV01,SV01","SAMPLE"));
            expect("roster must belong to teacher's assigned course",403,()->l.create("SV01,SV03","SAMPLE"));
            l.create("SV01,SV02","SAMPLE");
            check("OPEN with empty receipt count", "0".equals(l.get("gv5","").get("logged")));
            expect("student cannot alter session",403,()->l.post("SV01","/close"));
            expect("different instructor cannot access",403,()->l.get("gv6",""));
            expect("non-member cannot see a receipt",403,()->l.get("SV03","/me"));
            expect("role/ID injection rejected",400,()->l.post("SV01","/tickets","code","111111","student","SV02"));
            String old=l.get("gv5","/code").get("code");
            l.t.now+=596000;
            expect("rotated classroom code",403,()->l.post("SV01","/tickets","code",old));
            var a=l.ticket("SV01");var b=l.ticket("SV02");
            check("ticket clipped to deadline, not evidence of a check-in",a.get("expires").equals("1797210600000")
                  && "NO_RECORD".equals(l.get("SV01","/me").get("decision")));
            expect("second live ticket disallowed",409,()->l.ticket("SV01"));
            byte[] p=packet(a);
            byte[] broken=p.clone();broken[30]^=1;
            check("invalid tag never writes",l.book.udp(broken)==null && "0".equals(l.get("gv5","").get("logged")));
            l.t.now+=3000;
            var first=recv(l.book,a,p);
            check("success after commit",first.status==1 && first.at==1797210599000L);
            check("same ticket, different logical ID ignored",l.book.udp(packet(a))==null);
            l.t.now+=1000;
            var duplicate=recv(l.book,a,p);
            var late=recv(l.book,b,packet(b));
            check("duplicate at closing still has original timestamp",duplicate.status==2 && duplicate.at==first.at);
            check("first arrival at closing rejected",late.status==3 && late.at==0);
            check("only one row stored, state is REVIEW",l.get("gv5","").get("logged").equals("1") &&
                  l.get("gv5","").get("state").equals("REVIEW"));
            expect("export before FINAL",409,()->l.get("gv5","/export"));
            l.t.now+=15000;
            check("at verification cutoff ignore packet",l.book.udp(p)==null);
            l.reopen();
            check("encrypted database re-open preserves receipt and original server time",
                  l.get("SV01","/me").get("at").equals("1797210599000"));
            l.sid="EDGE1";l.create("SV01,SV02","FULL");
            var e=l.ticket("SV01");var f=l.ticket("SV02");
            l.t.now+=10_000;
            check("exact expiry while still open",recv(l.book,e,packet(e)).status==4);
            l.post("gv5","/close");
            check("early close has priority",recv(l.book,f,packet(f)).status==3);
            l.sid="EDGE2";l.create("SV01","SAMPLE");
            var g=l.ticket("SV01");
            l.auth.logout(l.tokens.get("SV01"));
            check("logout also invalidates outstanding UDP ticket",l.book.udp(packet(g))==null);
        }
    }
    static void reviewCases() throws Exception {
        try(Lab l=new Lab()){
            l.add("gv5",true,"S5");l.add("SV01",false,"S5");l.add("SV02",false,"S5");
            l.create("SV01,SV02","SAMPLE");
            var a=l.ticket("SV01");recv(l.book,a,packet(a));
            expect("no appeal while OPEN",409,()->l.post("SV01","/appeal"));
            l.post("gv5","/close");
            expect("oversampling rejected",400,()->l.post("gv5","/sample","size","2","headcount","2"));
            var sample=l.post("gv5","/sample","size","1","headcount","2");
            check("discrepancy forces full review while preserving one random pick",
                  "SV01".equals(sample.get("sample"))&&"FULL".equals(sample.get("mode")));
            expect("one draw only",409,()->l.post("gv5","/sample","size","1","headcount","1"));
            String stale=l.get("gv5","").get("version");
            expect("open work blocks locking the register",409,()->l.post("gv5","/finalize","confirm",l.sid,"version",stale));
            expect("student cannot file for another student",400,()->l.post("SV02","/appeal","student","SV01"));
            l.post("SV02","/appeal");
            expect("pending cannot be overwritten by another request",409,()->l.post("SV02","/appeal"));
            String pin=l.post("SV01","/proof").get("pin");
            l.t.now+=45000;
            expect("45-second personal code expires",403,()->l.post("gv5","/review","student","SV01",
                   "decision","VERIFIED","seen","yes","reason","Khớp thẻ","pin",pin));
            String next=l.post("SV01","/proof").get("pin");
            expect("code alone does not prove presence",400,()->l.post("gv5","/review","student","SV01",
                   "decision","VERIFIED","seen","no","reason","Khớp thẻ","pin",next));
            l.post("gv5","/review","student","SV01","decision","VERIFIED","seen","yes","reason","Khớp thẻ","pin",next);
            expect("used proof cannot be replayed",403,()->l.post("gv5","/review","student","SV01",
                   "decision","VERIFIED","seen","yes","reason","Khớp thẻ","pin",next));
            expect("receipt and manual are distinct",409,()->l.post("gv5","/review","student","SV01",
                   "decision","MANUAL","seen","yes","reason","Kiểm thẻ","pin",""));
            expect("spreadsheet formula rejected",400,()->l.post("gv5","/review","student","SV02",
                   "decision","MANUAL","seen","yes","reason","=1+2","pin",""));
            l.post("gv5","/review","student","SV02","decision","MANUAL","seen","yes","reason","Có mặt, mất mạng","pin","");
            expect("stale tab cannot finalize",409,()->l.post("gv5","/finalize","confirm",l.sid,"version",stale));
            String ver=l.get("gv5","").get("version");
            expect("must confirm the right classroom",409,()->l.post("gv5","/finalize","confirm","OTHER","version",ver));
            l.post("gv5","/finalize","confirm",l.sid,"version",ver);
            check("CSV excludes fabricated hours, escapes commas",l.get("gv5","/export").get("csv")
                  .contains("LTM04,SV02,,MANUAL,\"Có mặt, mất mạng\""));
            check("teacher can inspect review history",l.get("gv5","/audit").get("audit").contains("MANUAL"));
            expect("audit is private",403,()->l.get("SV02","/audit"));
            expect("post-final review refused",409,()->l.post("gv5","/review"));
            l.reopen();
            check("final decisions persist across database close",l.get("SV02","/me").get("decision").equals("MANUAL"));
            l.sid="RECOUNT";l.create("SV01,SV02","SAMPLE");l.post("gv5","/close");
            l.post("gv5","/sample","size","0","headcount","1");
            l.post("gv5","/review","student","SV01","decision","ABSENT","seen","no","reason","Đã gọi lại","pin","");
            l.post("gv5","/review","student","SV02","decision","ABSENT","seen","no","reason","Kiểm lại","pin","");
            expect("mismatched headcount blocks finalization",409,()->l.post("gv5","/finalize","confirm",l.sid,
                    "version",l.get("gv5","").get("version")));
            l.post("gv5","/recount","headcount","0","reason","Đếm lại sau khi kiểm tra");
            check("audited recount resolves mismatch",l.post("gv5","/finalize","confirm",l.sid,
                    "version",l.get("gv5","").get("version")).get("state").equals("FINAL"));
        }
    }
    static void httpCases() throws Exception {
        try(Lab l=new Lab()){
            l.add("gv5",true,"S5");l.add("SV01",false,"S5");l.add("SV02",false,"S5");
            try(Host h=new Host(l.book,l.auth,l.folder)){
                check("bind both transports only on dynamic loopback ports",h.http()>0&&h.port()>0);
                Client gv=new Client("127.0.0.1",h.http(),h.port(),h.certificate());
                Client sv=new Client("127.0.0.1",h.http(),h.port(),h.certificate());
                try{
                    var untrusted=java.net.URI.create("https://127.0.0.1:"+h.http()+"/v2/sessions/LTM04").toURL();
                    var c=(javax.net.ssl.HttpsURLConnection)untrusted.openConnection(java.net.Proxy.NO_PROXY);
                    c.setConnectTimeout(4000);c.setReadTimeout(4000);
                    c.getResponseCode();throw new AssertionError("unknown certificate");
                }catch(javax.net.ssl.SSLHandshakeException e){check("no trust by default on local TLS",true);}
                expect("anonymous HTTPS denied",401,()->sv.get("/sessions/LTM04"));
                gv.login("gv5",l.passwords.get("gv5"),l.pairs.get("gv5").getPrivate());
                sv.login("SV01",l.passwords.get("SV01"),l.pairs.get("SV01").getPrivate());
                String s="/sessions/LTM04";
                var opened=gv.post("/sessions","sid","LTM04","students","SV01,SV02","seconds","600","mode","SAMPLE");
                check("create over HTTPS",opened.get("state").equals("OPEN"));
                expect("student cannot read roster over HTTPS",403,()->sv.get(s));
                expect("HTTP payload limit",413,()->sv.post(s+"/tickets","code","x".repeat(9000)));
                expect("duplicate fields forbidden",400,()->sv.raw("POST",s+"/tickets","code=1&code=2"));
                expect("GET does not issue tickets",405,()->sv.get(s+"/tickets"));
                String code=gv.get(s+"/code").get("code");
                var ticket=sv.post(s+"/tickets","code",code);
                byte[] full=packet(ticket);
                try(var sock=new java.net.DatagramSocket()){
                    sock.connect(java.net.InetAddress.getByName("127.0.0.1"),h.port());
                    var oversized=Arrays.copyOf(full,1500);
                    sock.send(new java.net.DatagramPacket(oversized,oversized.length));
                    sock.setSoTimeout(250);
                    try{sock.receive(new java.net.DatagramPacket(new byte[80],80));throw new AssertionError("overlong receive");}
                    catch(java.net.SocketTimeoutException correct){check("overlong packet prefix cannot create a receipt",
                              gv.get(s).get("logged").equals("0"));}
                }
                var res=sv.send("LTM04",ticket);
                check("actual two-channel check-in",res.status.equals("RECORDED")&&res.at==l.t.now&&res.sends==1);
                check("receipt lookup verifies student only",sv.get(s+"/me").get("student").equals("SV01"));
                gv.post(s+"/close");
                gv.post(s+"/sample","size","1","headcount","1");
                String pin=sv.post(s+"/proof").get("pin");
                gv.post(s+"/review","version",gv.get(s).get("version"),"student","SV01","decision","VERIFIED","seen","yes","reason","Thẻ khớp","pin",pin);
                gv.post(s+"/finalize","confirm","LTM04","version",gv.get(s).get("version"));
                String report=gv.get(s+"/export").get("csv");
                check("UTF-8 CSV keeps all roster rows",report.contains("Thẻ khớp")&&report.contains("SV02,,NO_RECORD"));
                sv.logout();
                expect("cleared local session",401,()->sv.get(s+"/me"));
            }
        }
    }
    static void weakened()throws Exception{
        try(Lab l=new Lab()){
            l.add("gv5",true,"S5");l.add("SV01",false,"S5");
            try(Host h=new Host(l.book,l.auth,l.folder)){
                var sv=new Client("127.0.0.1",h.http(),h.port(),h.certificate());
                sv.login("SV01",l.passwords.get("SV01"),l.pairs.get("SV01").getPrivate());
                l.sid="FOREIGN";l.create("SV01","SAMPLE");
                String pin=l.get("gv5","/code").get("code");
                var grant=sv.post("/sessions/FOREIGN/tickets","code",pin);
                expect("client must refuse a ticket from another session before it sends",400,
                    ()->sv.send("OTHER",grant));
                check("wrong session produced no writes",l.get("gv5","").get("logged").equals("0"));
                String[] expected={"RECORDED","ALREADY_RECORDED","RECORDED","FOUND_HTTPS","NEEDS_REVIEW",
                                    "RECORDED","ALREADY_RECORDED","RECORDED"};
                int[] counts={1,2,2,3,3,1,2,2};
                for(Relay.Case type:Relay.Case.values()){
                    int i=type.ordinal();
                    try(var relay=new Relay(h,type)){
                        l.sid="LAB"+i;
                        l.create("SV01","SAMPLE");
                        Client sender=new Client("127.0.0.1",h.http(),relay.port(),h.certificate());
                        sender.login("SV01",l.passwords.get("SV01"),l.pairs.get("SV01").getPrivate());
                        String code=l.get("gv5","/code").get("code");
                        var ticket=sender.post("/sessions/"+l.sid+"/tickets","code",code);
                        long start=System.nanoTime();
                        var got=sender.send(l.sid,ticket);
                        long ms=(System.nanoTime()-start)/1000000;
                        long at=Long.parseLong(sender.get("/sessions/"+l.sid+"/me").get("at"));
                        check("UDP "+type+" result, retries, identical bytes and DB ("+ms+"ms)",
                            got.status.equals(expected[i])&&got.at==at&&got.sends==counts[i]&&relay.sameBytes
                            &&relay.requests==counts[i]&&at==(type==Relay.Case.NO_UDP?0:l.t.now)
                            &&(counts[i]!=3||(ms>=6900&&ms<18000)));
                    }
                }
                try(var relay=new Relay(h,Relay.Case.NO_UDP)){
                    l.sid="STOP1";l.create("SV01","SAMPLE");
                    var client=new Client("127.0.0.1",h.http(),relay.port(),h.certificate());
                    client.login("SV01",l.passwords.get("SV01"),l.pairs.get("SV01").getPrivate());
                    var ticket=client.post("/sessions/STOP1/tickets","code",l.get("gv5","/code").get("code"));
                    var future=CompletableFuture.supplyAsync(()->client.send("STOP1",ticket));
                    for(int i=0;i<100&&relay.requests==0;i++)Thread.sleep(10);
                    client.cancel();
                    check("cancel stops blocked socket",future.get(2,TimeUnit.SECONDS).status.equals("CANCELLED"));
                }
            }
        }
    }
    static void continuity()throws Exception{
        try(Lab l=new Lab()){
            l.add("gv5",true,"S5");l.add("SV01",false,"S5");l.add("SV02",false,"S5");
            l.create("SV01,SV02","SAMPLE");
            var old=l.ticket("SV01");
            l.login("SV01");
            var second=l.ticket("SV01");
            check("re-login releases stale grant without admitting it",
                l.book.udp(packet(old))==null&&recv(l.book,second,packet(second)).status==1);
            var b=l.ticket("SV02");l.t.now+=10000;
            var c=l.ticket("SV02");
            check("a lost ticket response can be replaced after 10 seconds",
                  recv(l.book,b,packet(b)).status==4&&recv(l.book,c,packet(c)).status==1);
            l.post("gv5","/close");
            l.post("gv5","/sample","size","2","headcount","2");
            String pin=l.post("SV01","/proof").get("pin");
            l.login("SV01");
            expect("proof from a revoked session is invalid",403,()->l.post("gv5","/review","student","SV01",
                    "decision","VERIFIED","seen","yes","reason","Khớp thẻ","pin",pin));
            String v=l.get("gv5","").get("version");
            l.post("gv5","/review","student","SV01","decision","DIRECT","seen","yes","reason","Thẻ, hết pin","pin","");
            expect("stale review cannot overwrite a teacher decision",409,()->l.post("gv5","/review","student","SV01",
                     "decision","ABSENT","seen","no","reason","Sai danh sách","pin","","version",v));
            expect("stale recount refused",409,()->l.post("gv5","/recount","headcount","1","reason","Đếm lại","version",v));
            l.post("gv5","/review","student","SV02","decision","ABSENT","seen","no","reason","Đã gọi lại hai lần","pin","");
            check("counterexample to sampling forces full review",l.get("gv5","").get("mode").equals("FULL"));
            expect("cannot be confirmed when counts disagree",409,()->l.post("gv5","/finalize","confirm",l.sid,
                    "version",l.get("gv5","").get("version")));
            var n=l.auth.challenge("SV01");l.auth.challenge("SV01");
            check("a simultaneous challenge does not invalidate a legitimate login",l.auth.require(
                 l.auth.login("SV01",l.passwords.get("SV01"),n,signed(l.pairs.get("SV01").getPrivate(),"SV01",n)))
                 .id().equals("SV01"));
            expect("device key already mapped to another student",409,()->l.auth.enroll(
                "SV03",false,"S5",l.passwords.get("SV01"),l.pairs.get("SV01").getPublic()));
        }
    }

    static void recovery()throws Exception{
        try(Lab l=new Lab()){
            l.add("gv5",true,"S5");l.add("SV01",false,"S5");l.create("SV01","FULL");
            String s="/sessions/LTM04";
            byte[] sent;
            Client phone;
            try(Host server=new Host(l.book,l.auth,l.folder)){
                phone=new Client("127.0.0.1",server.http(),server.port(),server.certificate());
                phone.login("SV01",l.passwords.get("SV01"),l.pairs.get("SV01").getPrivate());
                var grant=phone.post(s+"/tickets","code",l.get("gv5","/code").get("code"));
                sent=packet(grant);
                // Test fixture only. A constraint deliberately fails a write, without filling a real disk.
                String url="jdbc:h2:file:"+l.folder.resolve("journal").toAbsolutePath()+";CIPHER=AES";
                try(var second=java.sql.DriverManager.getConnection(url,"lab",l.secret+" "+l.secret);
                    var q=second.createStatement()){
                    q.execute("ALTER TABLE receipts ADD CONSTRAINT temporary_failure CHECK (recorded < 0)");
                    check("no ACK and no row when the database rejects the insert",
                      l.book.udp(sent)==null&&l.get("gv5","").get("logged").equals("0"));
                    q.execute("ALTER TABLE receipts DROP CONSTRAINT temporary_failure");
                }
                check("same datagram commits after recovery",recv(l.book,grant,sent).status==1);
                check("last receipt preserved before server shutdown",l.get("gv5","").get("logged").equals("1"));
                l.t.now+=900000;
                check("expired API token requires re-authentication",phone.reconcile(l.sid,3).status.equals("RELOGIN"));
            }
            check("both endpoints unavailable never implies absence or success",phone.reconcile(l.sid,3).status.equals("UNCERTAIN"));
            var users=new Auth(l.t);
            users.enroll("SV01",false,"S5",l.passwords.get("SV01"),l.pairs.get("SV01").getPublic());
            l.book.close();
            l.book=new Book(l.folder.resolve("journal"),l.secret,users,l.t);
            try(Host other=new Host(l.book,users,l.folder)){
                check("old datagram after server restart has no live ticket",l.book.udp(sent)==null);
                var fresh=new Client("127.0.0.1",other.http(),other.port(),other.certificate());
                fresh.login("SV01",l.passwords.get("SV01"),l.pairs.get("SV01").getPrivate());
                var result=fresh.reconcile(l.sid,0);
                check("restore the receipt only by HTTPS after server and identity restart",
                     result.status.equals("FOUND_HTTPS")&&result.at==1797210000000L);
                check("after restart the server evaluates the deadline",fresh.get(s+"/me").get("state").equals("REVIEW"));
            }
        }
        try(Lab l=new Lab()){
            l.add("gv5",true,"S5");l.add("SV01",false,"S5");
            l.create("SV01","SAMPLE");
            String bad=l.get("gv5","/code").get("code").equals("000000")?"000001":"000000";
            for(int i=0;i<5;i++)try{l.post("SV01","/tickets","code",bad);}catch(Reject ex){if(ex.code!=403)throw ex;}
            expect("bounded code trials",429,()->l.ticket("SV01"));
            l.t.now+=60000;
            var grant=l.ticket("SV01");
            check("code attempts expire on sliding limit",recv(l.book,grant,packet(grant)).status==1);
            l.post("gv5","/close");l.post("gv5","/sample","size","1","headcount","1");
            l.post("gv5","/review","student","SV01","decision","PENDING","seen","no","reason","Hẹn đối chiếu","pin","");
            expect("pending prevents final even when totals match",409,()->l.post("gv5","/finalize",
                   "confirm",l.sid,"version",l.get("gv5","").get("version")));
        }
    }

    static void reorder()throws Exception{
        try(Lab l=new Lab()){
            l.add("gv5",true,"S5");l.add("SV01",false,"S5");l.add("SV02",false,"S5");l.create("SV01,SV02","SAMPLE");
            try(Host h=new Host(l.book,l.auth,l.folder)){
                var t=l.ticket("SV01");byte[] p=packet(t);
                try(var relay=new Relay(h,Relay.Case.REORDER,true);
                    var socket=new java.net.DatagramSocket()){
                    socket.connect(java.net.InetAddress.getByName("127.0.0.1"),relay.port());
                    socket.setSoTimeout(3000);
                    for(int i=0;i<2;i++)socket.send(new java.net.DatagramPacket(p,p.length));
                    List<Wire.Msg> received=new ArrayList<>();
                    for(int i=0;i<2;i++){
                        var packet=new java.net.DatagramPacket(new byte[72],72);
                        socket.receive(packet);
                        received.add(Wire.open(bytes(t,"down"),Arrays.copyOf(packet.getData(),packet.getLength()),2));
                    }
                    var first=received.get(0);var second=received.get(1);
                    check("true ACK reversal 2 then 1, same time, same rid and only one row",
                          first.status==2&&second.status==1&&first.at==second.at&&first.at==l.t.now
                          &&Arrays.equals(first.rid,second.rid)&&relay.sameBytes&&l.get("gv5","").get("logged").equals("1"));
                }
                try(var relay=new Relay(h,Relay.Case.REORDER,true)){
                    var phone=Demo.connected(h,l,"SV02",relay.port());
                    var ticket=phone.post("/sessions/LTM04/tickets","code",l.get("gv5","/code").get("code"));
                    var answer=phone.send(l.sid,ticket);
                    check("client accepts valid second ACK first, book has exactly two distinct people",
                         answer.sends==2&&answer.status.equals("ALREADY_RECORDED")&&answer.at==l.t.now&&relay.sameBytes
                         &&l.get("gv5","").get("logged").equals("2"));
                }
            }
        }
    }

    public static void main(String[] args) throws Exception {
        if(args.length==0){wireCases();identity();bookCases();}
        if(args.length==0||args[0].equals("review"))reviewCases();
        if(args.length==0||args[0].equals("web"))httpCases();
        if(args.length==0||args[0].equals("loss"))weakened();
        if(args.length==0||args[0].equals("extra"))continuity();
        if(args.length==0||args[0].equals("recover"))recovery();
        if(args.length==0||args[0].equals("order"))reorder();
        System.out.println("PASS "+count);
    }
}
