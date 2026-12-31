package vn.astrax.anti.analysis;

import java.util.ArrayList;
import java.util.List;

/** Phân tích chuỗi xoay. Thuần Java (test được), mỗi người chơi một đối tượng. */
public final class RotationAnalyzer {
    public record Finding(String check, String info) {}
    public static final int WINDOW = 40;
    private static final double SCALE = 1 << 24;
    private static final long MIN_GCD = 131072L;

    private final double[][] win = new double[WINDOW][2];
    private int count;
    private float lastYaw, lastPitch;
    private double lastDy, lastDp, s0, s1;
    private boolean ready;
    private float olderYaw;

    public synchronized void reset() { ready = false; count = 0; lastDy = lastDp = s0 = s1 = 0; }

    public synchronized List<Finding> accept(float yaw, float pitch, boolean rotated,
                                             boolean combat, boolean justAttacked, double snapAngle) {
        List<Finding> out = new ArrayList<>(1);
        if (!ready) {
            if (rotated) { lastYaw = olderYaw = yaw; lastPitch = pitch; ready = true; }
            return out;
        }
        double dy = rotated ? Math.abs(Stats.wrap(yaw - lastYaw)) : 0;
        double dp = rotated ? Math.abs(pitch - lastPitch) : 0;
        // client thật không thể ngửa/cúi quá 90 độ
        if (rotated && Math.abs(pitch) > 90.01) out.add(new Finding("bad-pitch", "pitch=" + pitch));
        // xoay giật tới mục tiêu rồi trả về đúng góc cũ (silent aura)
        if (rotated && justAttacked && Math.abs(Stats.wrap(lastYaw - olderYaw)) > 30
                && Math.abs(Stats.wrap(yaw - olderYaw)) < 2)
            out.add(new Finding("snap-back", "yaw=" + Math.abs(Stats.wrap(lastYaw - olderYaw))));
        olderYaw = lastYaw;
        if (rotated) { lastYaw = yaw; lastPitch = pitch; }

        if (s1 > snapAngle && s0 < 3 && dy < 3 && justAttacked)
            out.add(new Finding("aim-snap", "yaw=" + s1));
        s0 = s1;
        s1 = dy;
        if (!rotated || !combat) return out;

        win[count % WINDOW][0] = dy;
        win[count % WINDOW][1] = dp;
        count++;

        if (dp > 0 && dp < 5 && lastDp > 0 && lastDp < 5 && Math.abs(pitch) < 89) {
            long g = gcd(Math.round(dp * SCALE), Math.round(lastDp * SCALE));
            if (g < MIN_GCD) out.add(new Finding("aim-gcd", "gcd=" + g));
        }
        if (dy > 1.5 && dp > 0.1 && Math.abs(dy - lastDy) < 1e-4 && Math.abs(dp - lastDp) < 1e-4)
            out.add(new Finding("aim-constant", "dy=" + dy));
        lastDy = dy;
        lastDp = dp;
        return out;
    }

    /** 7 đặc trưng ML (cùng thứ tự với tools/train.py), null nếu chưa đủ mẫu. */
    public synchronized double[] features() {
        if (count < WINDOW) return null;
        double[] y = new double[WINDOW], p = new double[WINDOW], acc = new double[WINDOW - 1];
        double zero = 0;
        for (int i = 0; i < WINDOW; i++) {
            double[] s = win[(count + i) % WINDOW];
            y[i] = s[0];
            p[i] = s[1];
            if (s[0] == 0) zero++;
        }
        for (int i = 1; i < WINDOW; i++) acc[i - 1] = Math.abs(y[i] - y[i - 1]);
        return new double[]{Stats.mean(y), Stats.std(y), Stats.mean(p), Stats.std(p),
                Stats.mean(acc), Stats.std(acc), zero / WINDOW};
    }

    private static long gcd(long a, long b) {
        while (b > 16384) { long t = a % b; a = b; b = t; }
        return a;
    }
}
