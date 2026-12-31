package vn.astrax.anti.analysis;

public final class Stats {
    private Stats() {}
    public static double mean(double[] a) {
        double s = 0;
        for (double v : a) s += v;
        return a.length == 0 ? 0 : s / a.length;
    }
    public static double std(double[] a) {
        double m = mean(a), s = 0;
        for (double v : a) s += (v - m) * (v - m);
        return a.length == 0 ? 0 : Math.sqrt(s / a.length);
    }
    public static float wrap(float a) {
        a %= 360;
        if (a >= 180) a -= 360;
        if (a < -180) a += 360;
        return a;
    }
}
