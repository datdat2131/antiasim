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

/** Thi hành lệnh theo punishments.yml. Chỉ dùng trên main thread. */
final class PunishmentService {
    private record Group(String name, Set<String> checks, long windowMs, int minWaves, List<PunishPlan.Command> commands) {}

    private final AstraxAnti plugin;
    final Punishments history = new Punishments();
    private final PunishPlan schedule = new PunishPlan();
    private final List<Group> groups = new ArrayList<>();
    private final Map<String, Map<UUID, Long>> seen = new HashMap<>();
    private final Map<String, Long> lastAlert = new HashMap<>();
    private final Deque<Long> recent = new ArrayDeque<>();
    private final Set<UUID> pending = new HashSet<>();
    private YamlConfiguration yml;
    private boolean tripped;

    PunishmentService(AstraxAnti plugin) {
        this.plugin = plugin;
        Path file = plugin.getDataFolder().toPath().resolve("kicks.properties");
        if (Files.exists(file)) {
            try (var in = Files.newBufferedReader(file)) {
                history.kickData().load(in);
            } catch (IOException e) {
                plugin.getLogger().warning("Đọc kicks.properties lỗi: " + e.getMessage());
            }
        }
        reload();
    }

    void reload() {
        File file = new File(plugin.getDataFolder(), "punishments.yml");
        if (!file.exists()) plugin.saveResource("punishments.yml", false);
        yml = YamlConfiguration.loadConfiguration(file);
        groups.clear();
        seen.clear();
        schedule.reset("");
        tripped = false;
        var section = yml.getConfigurationSection("Punishments");
        if (section == null) {
            plugin.getLogger().warning("punishments.yml kiểu cũ hoặc viết sai: sẽ không cảnh báo/phạt. Hãy xoá file đó.");
            return;
        }
        for (String name : section.getKeys(false)) {
            String path = "Punishments." + name + ".";
            List<PunishPlan.Command> commands = new ArrayList<>();
            for (String line : yml.getStringList(path + "commands")) {
                var c = PunishPlan.parse(line);
                if (c == null) plugin.getLogger().warning("Lệnh viết sai ở nhóm " + name + ": " + line);
                else commands.add(c);
            }
            groups.add(new Group(name, new HashSet<>(yml.getStringList(path + "checks")),
                    yml.getLong(path + "remove-violations-after", 300) * 1000L,
                    yml.getInt(path + "min-waves", 2), commands));
        }
    }

    private long windowOf(String check) {
        for (Group g : groups) if (g.checks().contains(check)) return g.windowMs();
        return 300_000L;
    }

    /** Số lần vi phạm còn hiệu lực của từng check. */
    Map<String, Integer> counts(UUID id) {
        Map<String, Integer> out = new TreeMap<>();
        long now = System.currentTimeMillis();
        history.counts(id, now, 86_400_000L).keySet().forEach(check -> {
            int n = history.counts(id, now, 86_400_000L, check, windowOf(check));
            if (n > 0) out.put(check, n);
        });
        return out;
    }

    int count(UUID id) { return history.kickCount(id, System.currentTimeMillis(), 30L * 86_400_000L); }

    void evaluate(Player p, String check, double quality, String verbose) {
        UUID id = p.getUniqueId();
        String mode = yml.getString("mode", "dry-run");
        if (mode.equals("off") || mode.equals("false")) return;
        long now = System.currentTimeMillis();
        Map<UUID, Long> who = seen.computeIfAbsent(check, k -> new HashMap<>());
        who.put(id, now);
        who.values().removeIf(t -> now - t > 600_000);

        for (Group g : groups) {
            if (!g.checks().contains(check)) continue;
            int vl = counts(id).entrySet().stream().filter(e -> g.checks().contains(e.getKey()))
                    .mapToInt(Map.Entry::getValue).sum();
            PunishPlan.Command punish = null;
            String punishKey = null;
            for (int i = 0; i < g.commands().size(); i++) {
                var c = g.commands().get(i);
                String key = id + "/" + g.name() + "/" + i;
                if (!schedule.due(key, c, vl)) continue;
                if (!c.punishes()) {
                    schedule.mark(key, vl);
                    notice(p, check, c.action(), vl, verbose);
                } else if (punish == null || c.threshold() >= punish.threshold()) {
                    punish = c;                     // chỉ chạy hình phạt nặng nhất đang đến hạn
                    punishKey = key;
                }
            }
            // ML không bao giờ tự phạt
            if (punish != null && !check.equals("ml")
                    && allowed(p, g, check, quality, now)) {
                schedule.mark(punishKey, vl);
                run(p, check, punish.action(), vl, verbose, mode.equals("enforce"));
            }
        }
    }

    private boolean allowed(Player p, Group g, String check, double quality, long now) {
        UUID id = p.getUniqueId();
        if (tripped || pending.contains(id) || quality < yml.getDouble("safety.min-quality")) return false;
        if (Long.parseLong(history.kickData().getProperty("safe." + id, "0")) > now) return false;
        if (history.waves(id, g.checks(), now, g.windowMs(), 30_000L) < g.minWaves()) return false;
        if (seen.get(check).size() >= yml.getInt("safety.same-check-players", 4)) {
            record("NGHI CHECK LỖI: " + check + " đang báo nhiều người, không phạt.");
            return false;
        }
        recent.removeIf(t -> now - t > 600_000);
        if (recent.size() >= yml.getInt("safety.max-punishments", 5)) {
            tripped = true;
            record("CẦU CHÌ: phạt quá nhiều trong 10 phút, đã ngưng. Kiểm tra rồi /astrax reload.");
            return false;
        }
        return true;
    }

    private void notice(Player p, String check, String action, int vl, String verbose) {
        String text = fill(plugin.getConfig().getString("alerts.format", "%player% %check_name% x%vl% (%verbose%)"),
                p, check, vl, verbose);
        if (action.equals("[log]")) {
            plugin.append("punishments.log", Instant.now() + " " + Text.plain(text));
        } else if (action.equals("[webhook]")) {
            plugin.notifyDiscord(Text.plain(text));
        } else {
            long now = System.currentTimeMillis();
            String key = p.getUniqueId() + check;
            if (now - lastAlert.getOrDefault(key, 0L) < plugin.getConfig().getLong("alerts.cooldown-seconds") * 1000) return;
            lastAlert.put(key, now);
            plugin.announce(text);
        }
    }

    private void run(Player p, String check, String action, int vl, String verbose, boolean enforce) {
        UUID id = p.getUniqueId();
        String command = fill(action, p, check, vl, verbose);
        if (!enforce) {
            record("DRY-RUN " + p.getName() + " sẽ chạy: " + command.replace("\n", " "));
            return;
        }
        recent.add(System.currentTimeMillis());
        pending.add(id);
        // chạy ở tick sau, tránh kick giữa lúc đang xử lý đòn đánh
        Bukkit.getScheduler().runTask(plugin, () -> {
            pending.remove(id);
            history.addKick(id, System.currentTimeMillis(), 30L * 86_400_000L);
            save();
            record("&cPHẠT &f" + p.getName() + " &7" + check + " x" + vl + ": " + command.replace("\n", " "));
            if (command.startsWith("[kick]")) p.kick(Text.of(command.substring(6).trim()));
            else dispatch(command);
        });
    }

    private static String fill(String s, Player p, String check, int vl, String verbose) {
        return s.replace("%player%", p.getName())
                .replace("%check_name%", check)
                .replace("%vl%", String.valueOf(vl))
                .replace("%verbose%", verbose)
                .replace("%ping%", String.valueOf(p.getPing()))
                .replace("%case%", Long.toString(System.currentTimeMillis(), 36).toUpperCase(Locale.ROOT));
    }

    void manualBan(Player p) { dispatch("ban " + p.getName() + " AstraxAnti (staff)"); }

    void reset(UUID id) {
        history.clearFlags(id);
        history.resetKicks(id);
        schedule.reset(id.toString());
        save();
    }

    /** Người bị bắt nhầm được miễn phạt tự động 24 giờ. */
    void falsePositive(UUID id, String name) {
        plugin.append("falsepositive.log", Instant.now() + " " + name + " " + counts(id));
        history.kickData().setProperty("safe." + id, Long.toString(System.currentTimeMillis() + 86_400_000L));
        reset(id);
    }

    private void dispatch(String command) { Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command); }

    private void record(String message) {
        plugin.announce(message);
        plugin.append("punishments.log", Instant.now() + " " + Text.plain(message));
        plugin.notifyDiscord(Text.plain(message));
    }

    private void save() {
        Path file = plugin.getDataFolder().toPath().resolve("kicks.properties");
        try (var out = Files.newBufferedWriter(file)) {
            history.kickData().store(out, "AstraxAnti");
        } catch (IOException e) {
            plugin.getLogger().warning("Ghi kicks.properties lỗi: " + e.getMessage());
        }
    }
}
