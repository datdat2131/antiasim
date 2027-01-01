package vn.astrax.anti.violation;

import java.util.HashMap;
import java.util.Map;

/** Lệnh xử phạt dạng "mốc:lặp lệnh". */
public final class PunishPlan {
    public record Command(int threshold, int interval, String action) {
        /** Lệnh đụng tới người chơi (kick, ban...), cần qua các lớp chống bắt nhầm. */
        public boolean punishes() {
            return !(action.equals("[alert]") || action.equals("[log]") || action.equals("[webhook]"));
        }
    }

    /** null nếu viết sai. */
    public static Command parse(String line) {
        var m = java.util.regex.Pattern.compile("(?s)(\\d{1,6}):(\\d{1,6}) +(.+)").matcher(line.trim());
        if (!m.matches() || Integer.parseInt(m.group(1)) == 0) return null;
        return new Command(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), m.group(3));
    }

    private final Map<String, Integer> fired = new HashMap<>();

    /** Lệnh đến hạn chưa. Chỉ coi là đã chạy khi gọi mark, nên lệnh bị hoãn vẫn chạy sau. */
    public boolean due(String key, Command c, int count) {
        if (count < c.threshold()) { fired.remove(key); return false; }
        Integer last = fired.get(key);
        if (last == null) return true;
        if (count < last) { fired.put(key, count); return false; }
        return c.interval() > 0 && count - last >= c.interval();
    }

    public void mark(String key, int count) { fired.put(key, count); }
    public void reset(String prefix) { fired.keySet().removeIf(k -> k.startsWith(prefix)); }
}
