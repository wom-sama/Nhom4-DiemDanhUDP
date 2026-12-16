package ltm;

import java.util.Map;

/** Client advice after normal retries. It cannot authorize a write or extend a deadline.
 *  Call only after re-reading /me. Times are hints. The server rechecks all conditions. */
enum RecoveryPlan {
    READ_AGAIN, RECEIPT, WAIT, ASK, CONTACT_TEACHER, FINAL_RESULT;

    static RecoveryPlan next(Map<String,String> me, String sid, String account,
                             long now, long previousExpiry, boolean alreadyOffered){
        if(me==null||sid==null||account==null||!sid.equals(me.get("sid"))||
                !account.equals(me.get("student")))return READ_AGAIN;
        long at;
        try{at=Long.parseLong(me.get("at"));}catch(NumberFormatException invalid){return READ_AGAIN;}
        if(at<0)return READ_AGAIN;
        if("FINAL".equals(me.get("state")))return FINAL_RESULT;
        if("REVIEW".equals(me.get("state")))return at>0?RECEIPT:CONTACT_TEACHER;
        if(!"OPEN".equals(me.get("state")))return READ_AGAIN;
        if(at>0)return RECEIPT;
        if(!"NO_RECORD".equals(me.get("decision"))||previousExpiry<=0||now<0)return READ_AGAIN;
        if(alreadyOffered)return CONTACT_TEACHER;
        return now<previousExpiry?WAIT:ASK;
    }
}
