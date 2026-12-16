package ltm;
import java.io.*;
import java.util.Map;
import java.security.PrivateKey;
import java.util.concurrent.*;

/** Compare scheduling only. The same real authenticated requests run in both branches. */
final class PairFlow {
    record Attempt(CompletableFuture<Client.Result> receipt,CompletableFuture<String> room){}
    static Attempt start(Executor workers,Client cl,Map<String,String> ticket,Room station,
                         PrivateKey device,boolean overlap) {
        String sid=ticket.get("sid");
        var receipt=CompletableFuture.supplyAsync(()->cl.send(sid,ticket),workers);
        var room=overlap ? CompletableFuture.supplyAsync(()->witness(cl,sid,station,device),workers)
                         : receipt.thenApplyAsync(done->witness(cl,sid,station,device),workers);
        return new Attempt(receipt,room);
    }
    private static String witness(Client cl,String sid,Room station,PrivateKey device){
        String path="/campus/"+sid;
        try{
            var challenge=cl.post(path+"/nonce");
            var proof=station.respond(challenge,device);
            return cl.raw("POST",path+"/presence",Form.encode(proof)).get("state");
        }catch(Reject e){return "HTTP_"+e.code;}
        catch(IOException|UncheckedIOException e){return "UNCERTAIN";}
        catch(Exception e){throw new CompletionException(e);}
    }
}
