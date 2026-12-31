package vn.astrax.anti.analysis;

import org.bukkit.util.BoundingBox;
import java.util.ArrayDeque;
import java.util.Deque;

/** Lịch sử hitbox 1 giây để bù trễ. Chỉ dùng trên main thread. */
public final class TargetHistory {
    private record Snap(long time, BoundingBox box) {}
    private final Deque<Snap> snaps = new ArrayDeque<>();

    public void add(long time, BoundingBox box) {
        snaps.addLast(new Snap(time, box));
        while (snaps.size() > 20) snaps.removeFirst();
    }

    /** Gộp các hitbox quanh thời điểm kẻ tấn công nhìn thấy (rộng lượng, tránh ban nhầm). */
    public BoundingBox around(long time, long slackMs, BoundingBox current) {
        BoundingBox out = null;
        for (Snap s : snaps)
            if (Math.abs(s.time - time) <= slackMs) {
                if (out == null) out = s.box.clone(); else out.union(s.box);
            }
        return out == null ? current.clone() : out;
    }
}
