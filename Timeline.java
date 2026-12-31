package vn.astrax.anti.analysis;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** Bộ nhớ vòng có giới hạn cho Replay Lab (khoảng 30 giây xoay liên tục). */
public final class Timeline {
    /** type: "rot" hoặc "hit"; bearing, distance chỉ có nghĩa với "hit". */
    public record Event(long t, String type, float yaw, float pitch, double bearing, double distance,
                        int target, int ping) {}
    private static final int MAX = 600;
    private final ArrayDeque<Event> events = new ArrayDeque<>(MAX);

    public synchronized void add(Event e) {
        if (events.size() == MAX) events.removeFirst();
        events.addLast(e);
    }

    public synchronized List<Event> copy() { return new ArrayList<>(events); }
}
