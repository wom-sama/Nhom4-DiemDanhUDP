package ltm;
final class Reject extends RuntimeException {
    final int code;
    Reject(int code){ super("HTTP "+code); this.code=code; }
    static void need(boolean ok,int code){ if(!ok)throw new Reject(code); }
}
