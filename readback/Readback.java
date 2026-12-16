package ltm;

import java.io.UncheckedIOException;
import java.util.Map;

/** One authorized read after an uncertain write. No resend and no assumptions about who changed the board. */
record Readback(String outcome, Map<String,String> board) {
    static Readback inspect(Client teacher, String sid, String previousVersion) {
        if (sid == null || !sid.matches("[A-Z][A-Z0-9]{2,15}") || previousVersion == null)
            throw new IllegalArgumentException("Expected lesson and version from an earlier GET");
        try {
            var current = Map.copyOf(teacher.get("/sessions/" + sid));
            if (!current.containsKey("version") || !current.containsKey("rows"))
                throw new IllegalStateException("Incomplete board");
            String state = previousVersion.equals(current.get("version")) ? "SAME_VERSION" : "CHANGED";
            return new Readback(state, current);
        } catch (UncheckedIOException unavailable) {
            return new Readback("UNKNOWN", Map.of());
        }
    }
}
