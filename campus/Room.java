package ltm;
import java.net.*;
import java.security.*;
import java.util.*;
import static ltm.Federation.*;

/**
 * Independent UDP endpoint in the lab. Receives a fixed-size commitment and replies
 * with a signature of exactly the same length. Real room confinement is NOT emulated.
 */
final class Room implements AutoCloseable{
    final String name;
    private final KeyPair station=Check.key();
    private final DatagramSocket socket;
    private final Thread listener;
    Room(String name)throws Exception{
        this.name=name;
        socket=new DatagramSocket(new InetSocketAddress("127.0.0.1",0));
        listener=new Thread(this::listen,"room-signer");
        listener.setDaemon(true);listener.start();
    }
    PublicKey publicKey(){return station.getPublic();}
    private void listen(){
        while(!socket.isClosed()){
            try{
                var packet=new DatagramPacket(new byte[65],65);socket.receive(packet);
                if(packet.getLength()!=64)continue;
                byte[] reply=sign(station.getPrivate(),attest(name,Arrays.copyOf(packet.getData(),64)));
                socket.send(new DatagramPacket(reply,reply.length,packet.getSocketAddress()));
            }catch(java.io.IOException e){if(!socket.isClosed())System.err.println("Room socket I/O failure");}
        }
    }
    static byte[] deviceBody(String room,String nonce){return bytes("G4-DEVICE-v1\n"+room+"\n"+nonce);}
    static byte[] commitment(String nonce,byte[] handset){
        try{
            byte[] request=Arrays.copyOf(dec(nonce),64);
            System.arraycopy(MessageDigest.getInstance("SHA-256").digest(handset),0,request,32,32);
            return request;
        }catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    static byte[] attest(String room,byte[] request){return bytes("G4-ROOM-v1\n"+room+"\n"+enc(request));}
    // Client/emulator side. No private station key is used by these two methods.
    byte[] exchange(byte[] commitment)throws Exception{
        try(var sock=new DatagramSocket()){
            sock.connect(InetAddress.getByName("127.0.0.1"),socket.getLocalPort());sock.setSoTimeout(2000);
            sock.send(new DatagramPacket(commitment,commitment.length));
            var reply=new DatagramPacket(new byte[65],65);sock.receive(reply);
            if(reply.getLength()!=64)throw new IllegalStateException("bad envelope");
            return Arrays.copyOf(reply.getData(),64);
        }
    }
    Map<String,String> respond(Map<String,String> challenge,PrivateKey key)throws Exception{
        String nonce=challenge.get("nonce");
        byte[] handset=sign(key,deviceBody(challenge.get("room"),nonce));
        byte[] answer=exchange(commitment(nonce,handset));
        return Map.of("nonce",nonce,"signature",enc(handset),"roomSig",enc(answer));
    }
    public void close()throws InterruptedException{
        socket.close();listener.join(2000);
        if(listener.isAlive())throw new IllegalStateException("room shutdown");
    }
}
