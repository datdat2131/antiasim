package vn.astrax.anti.analysis;

/** Khoá mục tiêu: sai số ngắm vừa nhỏ vừa ổn định trong khi mục tiêu di chuyển. */
public final class AimAnalyzer {
    private static final int N = 16;
    private final double[] error = new double[N], motion = new double[N];
    private int count, moving;
    private final boolean[] follow = new boolean[N];
    private double lastYaw;
    private double lastBearing;
    private int lastTarget = -1;

    /** bearing: yaw lý tưởng tới tâm mục tiêu; yaw: yaw thật của người đánh. */
    public boolean sample(int target, double bearing, double yaw, double maxMean, double maxStd) {
        if (target != lastTarget) { lastTarget = target; lastBearing = bearing; lastYaw = yaw; count = moving = 0; return false; }
        error[count % N] = Math.abs(Stats.wrap((float) (yaw - bearing)));
        double db = Stats.wrap((float) (bearing - lastBearing));
        double dy = Stats.wrap((float) (yaw - lastYaw));
        motion[count % N] = Math.abs(db);
        lastBearing = bearing;
        lastYaw = yaw;
        count++;
        if (Math.abs(db) > 3) follow[moving++ % N] = Math.abs(Stats.wrap((float) (dy - db))) < 0.8;
        if (moving >= N) {
            int same = 0;
            for (boolean f : follow) if (f) same++;
            if (same >= 12) { count = moving = 0; return true; }
        }
        if (count < N) return false;
        boolean locked = Stats.mean(motion) > 4
                && Stats.mean(error) < maxMean && Stats.std(error) < maxStd;
        if (locked) count = 0;
        return locked;
    }

    public double meanError() {
        double s = 0;
        for (int i = 0; i < Math.min(count, N); i++) s += error[i];
        return count == 0 ? 0 : s / Math.min(count, N);
    }
}
