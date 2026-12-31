package vn.astrax.anti;

import vn.astrax.anti.analysis.*;

final class PlayerData {
    final RotationAnalyzer rotation = new RotationAnalyzer();
    final AimAnalyzer aim = new AimAnalyzer();
    final ClickAnalyzer clicks = new ClickAnalyzer();
    final TargetHistory history = new TargetHistory();

    final Timeline timeline = new Timeline();
    final String session = java.util.UUID.randomUUID().toString().substring(0, 8);
    final java.util.Deque<Long> lags = new java.util.concurrent.ConcurrentLinkedDeque<>();
    long lastDump;

    int recentLags() {
        long old = System.currentTimeMillis() - 60_000;
        lags.removeIf(t -> t < old);
        return lags.size();
    }

    volatile boolean swung = true;
    volatile int swings;              // chỉ luồng netty ghi
    int hits;                         // chỉ main thread
    volatile long lastAttack, lastPacket, lagUntil;
    volatile boolean exempt = true, digging;
    volatile int ping;
    float yaw, pitch;                 // luồng netty
    int lastTarget, lastTick;
    double lastBearing;
    long lastHit;         // main thread
}
