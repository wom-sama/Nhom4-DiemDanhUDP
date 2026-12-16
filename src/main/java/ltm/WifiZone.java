package ltm;

import java.security.PublicKey;
import java.util.Set;
import java.util.regex.Pattern;
import static ltm.Federation.*;

/**
 * A room surveyed separately from the AP-to-room table. All distances are in cm
 * from the lower left of one floor plan. No position is read from a student.
 * The disk is an estimate, never a guarantee that a person was present.
 */
record WifiZone(String floor, int left, int bottom, int right, int top, Set<String> anchors) {
    enum Match { INSIDE, BORDER, OUTSIDE }
    record Reading(Match match, long observed, boolean fitsSomewhere) {}
    private static final Pattern DISTANCE=Pattern.compile("0|[1-9][0-9]{0,6}");
    private static final Pattern TIME=Pattern.compile("[1-9][0-9]{0,17}");
    private static final Pattern ID=Pattern.compile("[A-Z0-9]{1,20}");

    WifiZone {
        anchors=Set.copyOf(anchors);
        if(!ID.matcher(floor).matches() || left<0 || bottom<0 || left>=right || bottom>=top ||
           right>9_999_999 || top>9_999_999 || anchors.size()<3 ||
           !anchors.stream().allMatch(id->ID.matcher(id).matches()))
            throw new IllegalArgumentException("Invalid survey");
    }

    static byte[] message(String nonce, String cert, String ap, long at, String fix) {
        return bytes(String.join("\n","N4-LOC-1",nonce,cert,ap,Long.toString(at),fix));
    }

    // Called only after the AP signature and the device binding have been checked.
    Reading read(Classroom.Stamp s, PublicKey locator, String nonce, long receipt, long now) {
        String fix=s.fix();
        if(fix==null || fix.length()>128 || s.fixSignature()==null || s.fixSignature().length!=64)
            return null;
        String[] p=fix.split(",",-1);
        if(p.length!=8 || !floor.equals(p[0]) || !DISTANCE.matcher(p[1]).matches() ||
           !DISTANCE.matcher(p[2]).matches() || !DISTANCE.matcher(p[3]).matches() ||
           !TIME.matcher(p[4]).matches())return null;
        if(!anchors.contains(p[5]) || !anchors.contains(p[6]) || !anchors.contains(p[7]) ||
           p[5].equals(p[6]) || p[5].equals(p[7]) || p[6].equals(p[7]))return null;
        long observed=Long.parseLong(p[4]);
        int radius=Integer.parseInt(p[3]);
        if(radius==0 || observed<receipt || observed>now || now-observed>5_000)return null;
        if(!verify(locator,message(nonce,s.cert(),s.area(),s.observed(),fix),s.fixSignature()))return null;
        // With strict containment even the best seat cannot fit when the diameter reaches a wall pair.
        boolean fits=2L*radius<Math.min(right-left,top-bottom);
        return new Reading(classify(Integer.parseInt(p[1]),Integer.parseInt(p[2]),radius),observed,fits);
    }

    private Match classify(long x,long y,long r) {
        if(x-r>left && x+r<right && y-r>bottom && y+r<top)return Match.INSIDE;
        // Squared distance to the nearest point of the rectangle, including its corners.
        long dx=Math.max(0,Math.max(left-x,x-right));
        long dy=Math.max(0,Math.max(bottom-y,y-top));
        return dx*dx+dy*dy>r*r ? Match.OUTSIDE : Match.BORDER;
    }
}
