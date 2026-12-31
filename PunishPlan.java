package vn.astrax.anti.violation;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Luật xử phạt theo nhóm check. */
public final class PunishPlan {
    public record Group(String name, Set<String> checks, int flags, int minChecks, List<String> steps) {}

    /** Nhóm đầu tiên đạt ngưỡng, hoặc null. ML không bao giờ được tính. */
    public static Group match(Map<String, Integer> counts, List<Group> groups) {
        for (Group g : groups) {
            int total = 0, distinct = 0;
            for (var e : counts.entrySet()) {
                if (e.getKey().equals("ml") || !g.checks().contains(e.getKey())) continue;
                total += e.getValue();
                distinct++;
            }
            if (g.flags() > 0 && total >= g.flags() && distinct >= g.minChecks() && !g.steps().isEmpty()) return g;
        }
        return null;
    }

    /** previous = số lần đã bị phạt trước đó. */
    public static String step(Group g, int previous) {
        return g.steps().get(Math.max(0, Math.min(previous, g.steps().size() - 1)));
    }
}
