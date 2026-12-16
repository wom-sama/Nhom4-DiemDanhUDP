package ltm;

import java.util.Random;

/** Client experiment for /confirm WAIT_NETWORK only. Send the original proof, never
 * another CHECKIN, while the same user and challenge are still eligible. */
final class ConfirmationRetry {
    private ConfirmationRetry(){}
    static int pauseMillis(int attempts,long remainingMillis,Random jitter){
        if(attempts<1||attempts>=3)return -1;
        int delay=attempts==1?250+jitter.nextInt(3001):800+jitter.nextInt(3201);
        return delay+1000L<remainingMillis?delay:-1;
    }
}
