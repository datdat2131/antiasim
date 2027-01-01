package vn.astrax.anti.violation;

import java.util.*;

/** Đếm số lần vi phạm trong một khoảng thời gian, số lần kick, và quyết định xử phạt. */
public final class Punishments {
    private final Map<UUID, Map<String, Deque<Long>>> flags = new HashMap<>();
    private final Properties kicks = new Properties();

    public void flag(UUID id, String check, long now) {
        flags.computeIfAbsent(id, k -> new HashMap<>()).computeIfAbsent(check, k -> new ArrayDeque<>()).add(now);
    }

    public Map<String, Integer> counts(UUID id, long now, long windowMs) {
        Map<String, Integer> out = new TreeMap<>();
        flags.getOrDefault(id, Map.of()).forEach((check, times) -> {
            times.removeIf(t -> now - t > windowMs);
            if (!times.isEmpty()) out.put(check, times.size());
        });
        return out;
    }

    /** Số đợt tách biệt: mỗi đợt mới phải cách đầu đợt trước ít nhất gapMs. */
    public int waves(UUID id, Set<String> checks, long now, long windowMs, long gapMs) {
        List<Long> all = new ArrayList<>();
        flags.getOrDefault(id, Map.of()).forEach((check, times) -> {
            if (checks.contains(check)) for (long t : times) if (now - t <= windowMs) all.add(t);
        });
        Collections.sort(all);
        int n = 0;
        long start = 0;
        for (long t : all)
            if (n == 0 || t - start >= gapMs) { n++; start = t; }
        return n;
    }

    /** Số lần của một check trong cửa sổ riêng của nhóm (không xoá dữ liệu). */
    public int counts(UUID id, long now, long keepMs, String check, long windowMs) {
        int n = 0;
        for (long t : flags.getOrDefault(id, Map.of()).getOrDefault(check, new ArrayDeque<>()))
            if (now - t <= Math.min(windowMs, keepMs)) n++;
        return n;
    }

    public void clearFlags(UUID id) { flags.remove(id); }

    public int kickCount(UUID id, long now, long windowMs) {
        int n = 0;
        for (String s : kicks.getProperty(id.toString(), "").split(","))
            if (!s.isEmpty() && now - Long.parseLong(s) <= windowMs) n++;
        return n;
    }

    public int addKick(UUID id, long now, long windowMs) {
        StringBuilder b = new StringBuilder();
        for (String s : kicks.getProperty(id.toString(), "").split(","))
            if (!s.isEmpty() && now - Long.parseLong(s) <= windowMs) b.append(s).append(',');
        kicks.setProperty(id.toString(), b.append(now).toString());
        return kickCount(id, now, windowMs);
    }

    public void resetKicks(UUID id) { kicks.remove(id.toString()); }
    public Properties kickData() { return kicks; }
}
