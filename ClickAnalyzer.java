package vn.astrax.anti.analysis;

/** AutoClicker: nhịp click quá đều hoặc quá nhanh. */
public final class ClickAnalyzer {
    private final double[] gaps = new double[40];
    private int n;
    private long last;

    public synchronized String click(long nanos, double maxCv) {
        double gap = (nanos - last) / 1e6;
        last = nanos;
        if (gap > 500 || gap < 5) return null;   // nghỉ, hoặc gói dồn do lag
        gaps[n++] = gap;
        if (n < gaps.length) return null;
        n = 0;
        double mean = Stats.mean(gaps), cv = Stats.std(gaps) / mean, cps = 1000 / mean;
        return (cps > 22 || (cps > 9 && cv < maxCv)) ? String.format("cps=%.1f cv=%.3f", cps, cv) : null;
    }
}
