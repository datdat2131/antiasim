package vn.astrax.anti.violation;

import java.util.*;

/** VL và đồng thuận bằng chứng. Chỉ dùng trên main thread. */
public final class ViolationManager {
    public enum Level { INFO, REVIEW, PUNISH }
    public static final class Record {
        public String name;
        public final Map<String, Double> vl = new HashMap<>(), buffer = new HashMap<>();
        public final Deque<String> history = new ArrayDeque<>();
        public Level level = Level.INFO;
    }
    private final Map<UUID, Record> records = new HashMap<>();

    public static String category(String check) {
        return switch (check) {
            case "move-fix" -> "movement";
            case "trap" -> "trap";
            case "snap-back", "bad-pitch", "aim-gcd", "aim-constant", "aim-snap" -> "rotation";
            case "aim-lock", "silent-aim", "switch-aura" -> "target";
            case "ml" -> "ml";
            default -> "combat";
        };
    }

    public Record get(UUID id) { return records.computeIfAbsent(id, k -> new Record()); }
    public Map<UUID, Record> all() { return records; }

    /** true khi buffer đầy, tức là đáng ghi nhận một vi phạm. */
    public boolean add(UUID id, String check, double need) {
        Record r = get(id);
        double b = r.buffer.merge(check, 1.0, Double::sum);
        if (b < need) return false;
        r.buffer.put(check, 0.0);
        r.vl.merge(check, 1.0, Double::sum);
        return true;
    }

    public void decay(double amount) {
        for (Record r : records.values()) {
            r.vl.replaceAll((k, v) -> Math.max(0, v - amount));
            r.buffer.replaceAll((k, v) -> Math.max(0, v - 0.05));
            if (total(r) < 1) r.level = Level.INFO;
        }
    }

    public static double total(Record r) {
        return r.vl.values().stream().mapToDouble(Double::doubleValue).sum();
    }

    /** ML không bao giờ được tính là một nhóm bằng chứng. */
    public static boolean meets(Record r, int minCategories, double minVl) {
        Set<String> cats = new HashSet<>();
        double sum = 0;
        for (var e : r.vl.entrySet()) {
            String c = category(e.getKey());
            if (c.equals("ml") || e.getValue() < 0.5) continue;
            cats.add(c);
            sum += e.getValue();
        }
        return cats.size() >= minCategories && sum >= minVl;
    }
}
