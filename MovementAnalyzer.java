package vn.astrax.anti.analysis;

/**
 * Silent rotation không sửa hướng di chuyển: chạy nhanh lệch xa hướng nhìn gửi lên server.
 * Vanilla chỉ chạy nhanh được khi giữ phím tiến, tức lệch tối đa khoảng 45 độ.
 */
public final class MovementAnalyzer {
    private static final int NEEDED = 8;   // dài hơn quán tính sau một cú lật tâm
    private int streak;

    public static double offset(double dx, double dz, float yaw) {
        return Math.abs(Stats.wrap((float) (Math.toDegrees(Math.atan2(-dx, dz)) - yaw)));
    }

    public boolean tick(double dx, double dz, float yaw, boolean eligible) {
        if (!eligible) { streak = 0; return false; }
        double speed = Math.hypot(dx, dz);
        if (speed < 0.15 || speed > 1.0) return false;   // không có gói mới, hoặc dịch chuyển
        streak = offset(dx, dz, yaw) > 75 ? streak + 1 : 0;
        if (streak < NEEDED) return false;
        streak = 0;
        return true;
    }
}
