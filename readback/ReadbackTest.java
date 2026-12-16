package ltm;

import java.io.UncheckedIOException;
import java.net.SocketTimeoutException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static ltm.Demo.ensure;

/** Delay a teacher's request on either side of a real transaction while keeping the real read timeout. */
public final class ReadbackTest {
    private static final List<String> results = new ArrayList<>();
    private static void check(String name, boolean ok) {
        ensure(ok, name);
        results.add("OK " + (results.size()+1) + " " + name);
    }
    private static void denied(String name, int status, Runnable run) {
        try { run.run(); throw new AssertionError("not rejected: " + name); }
        catch (Reject error) { check(name + " (" + status + ")", error.code == status); }
    }
    private static Client connect(Check.Lab l, Host host, String name) throws Exception {
        var client = new Client("127.0.0.1",host.http(),host.port(),host.certificate());
        client.login(name, l.passwords.get(name), l.pairs.get(name).getPrivate());
        return client;
    }
    private static void write(Client gv, String path, String version, String choice) {
        gv.post(path+"/review", "student","SV01", "decision",choice, "pin","",
                "seen", choice.equals("MANUAL") ? "yes" : "no", "version",version,
                "reason", "Đã đối chiếu tại phòng");
    }
    private static final class Gate implements Host.Api {
        final Book book;
        final boolean after;
        final AtomicInteger writes = new AtomicInteger();
        final CountDownLatch blocked = new CountDownLatch(1), release = new CountDownLatch(1);
        final CompletableFuture<Integer> status = new CompletableFuture<>();
        Gate(Book book, boolean after) { this.book = book; this.after = after; }
        void hold() {
            blocked.countDown();
            try { ensure(release.await(35, TimeUnit.SECONDS), "gate deadline"); }
            catch (InterruptedException ex) {Thread.currentThread().interrupt();throw new AssertionError(ex);}
        }
        public Map<String,String> call(String token, String method, String path, Map<String,String> data) {
            if (!path.endsWith("/review") || writes.incrementAndGet()!=1)
                return book.handle(token,method,path,data);
            try {
                if (!after) hold();
                var answer = book.handle(token,method,path,data);
                if (after) hold();
                status.complete(200);
                return answer;
            } catch (Reject error) { status.complete(error.code); throw error; }
        }
    }
    private static void exercise(boolean after) throws Exception {
        try (var l = new Check.Lab()) {
            l.add("gv5",true,"S5"); l.add("gv6",true,"S5"); l.add("SV01",false,"S5");
            l.create("SV01","FULL");
            var gate = new Gate(l.book,after);
            String tag = after ? "after" : "before";
            String path = "/sessions/"+l.sid;
            Client gv;
            String version;
            try (var server = new Host(l.book,l.auth,l.folder,gate)) {
                gv = connect(l,server,"gv5");
                var other = connect(l,server,"gv6");
                gv.post(path+"/close");
                gv.post(path+"/sample","size","0","headcount",after ? "1" : "0");
                version = gv.get(path).get("version");
                try {
                    try {
                        write(gv,path,version,"MANUAL");
                        throw new AssertionError("expected read timeout");
                    } catch (UncheckedIOException ex) {
                        check(tag+" HTTPS timeout at the injected gate",
                              ex.getCause() instanceof SocketTimeoutException && gate.blocked.getCount()==0);
                    }
                    var current = Readback.inspect(gv,l.sid,version);
                    check(tag+" GET after an uncertain write", current.outcome().equals(after?"CHANGED":"SAME_VERSION"));
                    check(tag+" inspect returns fresh data",current.board().equals(gv.get(path)));
                    check(tag+" never retries POST", gate.writes.get()==1);
                    denied(tag+" no access for another teacher",403,()->Readback.inspect(other,l.sid,version));
                    if (after) {
                        check("can see committed manual decision", current.board().get("rows").contains(",SV01,,MANUAL,"));
                        denied("replaying stale version is rejected",409,()->write(gv,path,version,"MANUAL"));
                    } else {
                        check("original write is still in flight", !gate.status.isDone() &&
                                current.board().get("rows").contains(",SV01,,NO_RECORD,"));
                        // A human in a second tab records absence while the first command is still pending.
                        write(gv,path,version,"ABSENT");
                    }
                } finally { gate.release.countDown(); }
                check(tag+" delayed request outcome", gate.status.get(5,TimeUnit.SECONDS)==(after ? 200 : 409));
                var board = Readback.inspect(gv,l.sid,version);
                String decision = after ? "MANUAL" : "ABSENT";
                check(tag+" final decision",board.outcome().equals("CHANGED")
                       && board.board().get("rows").contains(",SV01,,"+decision+","));
                var log = gv.get(path+"/audit").get("audit");
                check(tag+" exactly one decision",log.lines().filter(x->x.contains("\tMANUAL\t") || x.contains("\tABSENT\t")).count()==1);
                gv.post(path+"/finalize","version",board.board().get("version"),"confirm",l.sid);
                check(tag+" final state after another read",Readback.inspect(gv,l.sid,version).board().get("state").equals("FINAL"));
            }
            var unknown = Readback.inspect(gv,l.sid,version);
            check(tag+" unavailable server stays unknown",unknown.outcome().equals("UNKNOWN") && unknown.board().isEmpty());
        }
    }
    public static void main(String[] args) throws Exception {
        exercise(true);
        exercise(false);
        Files.createDirectories(Path.of("readback"));
        String pass = "PASS " + results.size() + " readback";
        results.add(pass);
        Files.write(Path.of("readback/checks.txt"),results);
        System.out.println(pass);
    }
}
