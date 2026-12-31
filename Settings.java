package vn.astrax.anti;

import org.bukkit.configuration.file.FileConfiguration;
import java.util.HashMap;
import java.util.Map;

/** Ảnh chụp bất biến của config, đọc an toàn từ luồng netty. */
public record Settings(Map<String, Check> checks, double snapAngle, double lockMean, double lockStd,
                       double expand, double reachMax, double clickCv, long combatMs) {
    public record Check(boolean enabled, double buffer) {}

    static Settings load(FileConfiguration c) {
        Map<String, Check> m = new HashMap<>();
        for (String k : c.getConfigurationSection("checks").getKeys(false))
            m.put(k, new Check(c.getBoolean("checks." + k + ".enabled"), c.getDouble("checks." + k + ".buffer")));
        return new Settings(Map.copyOf(m), c.getDouble("thresholds.snap-angle"),
                c.getDouble("thresholds.lock-mean-error"), c.getDouble("thresholds.lock-std-error"),
                c.getDouble("thresholds.hitbox-expand"), c.getDouble("thresholds.reach-max"),
                c.getDouble("thresholds.click-cv"), c.getLong("combat-window-ms"));
    }
}
