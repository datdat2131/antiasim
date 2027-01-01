package vn.astrax.anti;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import vn.astrax.anti.violation.PunishPlan;
import vn.astrax.anti.violation.Punishments;

import java.io.File;
import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

/** Thi hành xử phạt. Chỉ dùng trên main thread. */
final class PunishmentService {
    private final AstraxAnti plugin;
    final Punishments history = new Punishments();
    private final Properties wave = new Properties();
    private final Deque<Long> recent = new ArrayDeque<>();
    private final Set<UUID> pending = new HashSet<>();
    private final List<PunishPlan.Group> groups = new ArrayList<>();
    private YamlConfiguration yml;
    private boolean tripped;
    private long lastWave = System.currentTimeMillis();

    PunishmentService(AstraxAnti plugin) {
        this.plugin = plugin;
        read("kicks.properties", history.kickData());
        read("banwave.properties", wave);
        reload();
    }

    void reload() {
        File file = new File(plugin.getDataFolder(), "punishments.yml");
        if (!file.exists()) plugin.saveResource("punishments.yml", false);
        yml = YamlConfiguration.loadConfiguration(file);
        groups.clear();
        tripped = false;
        var section = yml.getConfigurationSection("groups");
        if (section == null) {
            plugin.getLogger().warning("punishments.yml thiếu mục groups: sẽ không phạt ai.");
            return;
        }
        for (String name : section.getKeys(false)) {
            String path = "groups." + name + ".";
            groups.add(new PunishPlan.Group(name, new HashSet<>(yml.getStringList(path + "checks")),
                    yml.getInt(path + "flags"), yml.getInt(path + "min-checks"), yml.getStringList(path + "steps")));
        }
    }

    Map<String, Integer> counts(UUID id) {
        return history.counts(id, System.currentTimeMillis(), yml.getLong("window-minutes", 10) * 60_000L);
    }

    private long memory() { return yml.getLong("remember-days", 30) * 86_400_000L; }

    int count(UUID id) { return history.kickCount(id, System.currentTimeMillis(), memory()); }

    void evaluate(Player p, double quality) {
        UUID id = p.getUniqueId();
        String mode = yml.getString("mode", "dry-run");
        if (tripped || mode.equals("off") || mode.equals("false") || pending.contains(id) || quality < yml.getDouble("min-quality")) return;
        Map<String, Integer> counts = counts(id);
        PunishPlan.Group g = PunishPlan.match(counts, groups);
        if (g == null) return;
        // bằng chứng phải trải ra nhiều đợt, một pha lag hay một pha flick không đủ
        int needWaves = yml.getInt("groups." + g.name() + ".min-waves", yml.getInt("min-waves", 2));
        int waves = history.waves(id, g.checks(), System.currentTimeMillis(),
                yml.getLong("window-minutes", 10) * 60_000L, yml.getLong("wave-gap-seconds", 30) * 1000L);
        if (waves < needWaves) return;
        String chosen = PunishPlan.step(g, count(id));
        if (!chosen.startsWith("kick:") && !Punishments.strongEnough(counts,
                yml.getStringList("strong-checks"), yml.getInt("strong-flags-for-ban", 3)))
            chosen = g.steps().get(0);   // chưa đủ bằng chứng mạnh: chỉ dùng bước đầu
        String step = fill(chosen, p.getName(), id)
                .replace("%group%", g.name())
                .replace("%flags%", String.valueOf(counts.values().stream().mapToInt(Integer::intValue).sum()))
                .replace("%checks%", counts.keySet().toString())
                .replace("%case%", Long.toString(System.currentTimeMillis(), 36).toUpperCase(Locale.ROOT));

        if (!mode.equals("enforce")) {
            history.clearFlags(id);   // tránh lặp lại liên tục
            log("DRY-RUN " + p.getName() + " [" + g.name() + "] " + counts + " sẽ chạy: " + step);
            return;
        }
        long now = System.currentTimeMillis();
        recent.removeIf(t -> now - t > 600_000);
        if (recent.size() >= yml.getInt("safety.max-per-10-minutes", 5)) {
            tripped = true;
            log("CẦU CHÌ: phạt quá nhiều trong 10 phút, đã ngưng. Kiểm tra check rồi /astrax reload.");
            return;
        }
        recent.add(now);
        pending.add(id);
        // chạy ở tick sau, tránh kick giữa lúc đang xử lý đòn đánh
        Bukkit.getScheduler().runTask(plugin, () -> {
            pending.remove(id);
            history.addKick(id, System.currentTimeMillis(), memory());
            history.clearFlags(id);
            plugin.clearViolations(id);
            log("&cPHẠT &f" + p.getName() + " &8[&b" + g.name() + "&8] &7" + counts + ": " + step.replace("\n", " "));
            String shout = yml.getString("broadcast", "");
            if (!shout.isEmpty() && !step.startsWith("wave:"))
                for (Player online : Bukkit.getOnlinePlayers())
                    online.sendMessage(Text.of(shout.replace("%player%", p.getName())));
            if (step.startsWith("kick:")) {
                p.kick(Text.of(step.substring(5).trim()));
            } else if (step.startsWith("wave:")) {
                wave.setProperty(p.getName(), step.substring(5).trim());
                write("banwave.properties", wave);
            } else {
                dispatch(step);
            }
            write("kicks.properties", history.kickData());
        });
    }

    void manualBan(Player p) {
        dispatch(fill(yml.getString("manual-ban-command", "ban %player%"), p.getName(), p.getUniqueId()));
    }

    void reset(UUID id) {
        history.clearFlags(id);
        history.resetKicks(id);
        write("kicks.properties", history.kickData());
    }

    Set<String> waiting() { return wave.stringPropertyNames(); }

    boolean unqueue(String name) {
        boolean found = wave.remove(name) != null;
        if (found) write("banwave.properties", wave);
        return found;
    }

    /** Gọi mỗi phút. */
    void tick() {
        long every = yml.getLong("ban-wave.interval-minutes", 60) * 60_000L;
        if (every > 0 && yml.getString("mode", "").equals("enforce")
                && System.currentTimeMillis() - lastWave >= every) runWave();
    }

    int runWave() {
        lastWave = System.currentTimeMillis();
        int n = 0;
        for (String name : List.copyOf(wave.stringPropertyNames())) {
            dispatch(wave.getProperty(name));
            wave.remove(name);
            n++;
        }
        if (n > 0) {
            write("banwave.properties", wave);
            log("BAN WAVE: đã xử lý " + n + " người");
        }
        return n;
    }

    private static String fill(String s, String name, UUID id) {
        return s.replace("%player%", name).replace("%uuid%", id.toString());
    }

    private void dispatch(String command) {
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command);
    }

    private void log(String message) {
        plugin.announce(message);
        plugin.append("punishments.log", Instant.now() + " " + Text.plain(message));
        plugin.notifyDiscord(Text.plain(message));
    }

    private void read(String name, Properties into) {
        Path file = plugin.getDataFolder().toPath().resolve(name);
        if (!Files.exists(file)) return;
        try (var in = Files.newBufferedReader(file)) {
            into.load(in);
        } catch (IOException e) {
            plugin.getLogger().warning("Đọc " + name + " lỗi: " + e.getMessage());
        }
    }

    private void write(String name, Properties data) {
        Path file = plugin.getDataFolder().toPath().resolve(name);
        try (var out = Files.newBufferedWriter(file)) {
            data.store(out, "AstraxAnti");
        } catch (IOException e) {
            plugin.getLogger().warning("Ghi " + name + " lỗi: " + e.getMessage());
        }
    }
}
