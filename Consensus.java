package vn.astrax.anti.violation;

import java.util.*;

/** Gộp bằng chứng. confidence là điểm heuristic 0..1, KHÔNG phải xác suất đã hiệu chỉnh. */
public final class Consensus {
    public record Verdict(String label, double confidence, double quality, String explanation) {}

    public static double quality(int ping, int recentLags) {
        double q = 1 - Math.min(Math.max(ping, 0), 400) / 800.0 - recentLags * 0.1;
        return Math.max(0, Math.min(1, q));
    }

    public static Verdict evaluate(Map<String, Double> vl, double quality) {
        Map<String, Double> best = new TreeMap<>();
        // mỗi nhóm chỉ lấy tín hiệu mạnh nhất: các check cùng nhóm không độc lập
        vl.forEach((check, v) -> best.merge(ViolationManager.category(check), v, Math::max));
        best.remove("ml");
        best.values().removeIf(v -> v < 0.5);
        double miss = 1;
        for (double v : best.values()) miss *= 1 - Math.min(0.6, v / 10);
        double confidence = (1 - miss) * quality;
        String label;
        if (best.isEmpty() || quality < 0.5) label = "CHUA_DU_BANG_CHUNG";
        else if (best.size() >= 3 && confidence >= 0.7) label = "NGHI_TU_DONG_HOA";
        else if (best.size() >= 2) label = "NGHI_HO_TRO";
        else label = "THEO_DOI";
        return new Verdict(label, confidence, quality,
                "nhóm độc lập=" + best + ", chất lượng dữ liệu=" + String.format(Locale.ROOT, "%.2f", quality));
    }
}
