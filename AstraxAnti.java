package vn.astrax.anti;

import com.github.retrooper.packetevents.PacketEvents;
import com.google.gson.Gson;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import vn.astrax.anti.analysis.MlModel;
import vn.astrax.anti.integration.*;
import vn.astrax.anti.violation.Consensus;
import vn.astrax.anti.violation.ViolationManager;
import vn.astrax.anti.violation.ViolationManager.Level;

import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

public final class AstraxAnti extends JavaPlugin {
    final Map<UUID, PlayerData> data = new ConcurrentHashMap<>();
    volatile Settings settings;
    private volatile String stateJson = "{\"players\":[],\"stats\":{},\"checks\":{}}";
    private final Set<UUID> debuggers = new HashSet<>();
    private final ViolationManager violations = new ViolationManager();
    private final Map<String, Integer> stats = new TreeMap<>();
    private final Map<UUID, String> recording = new HashMap<>();
    private final Map<UUID, Long> lastMl = new HashMap<>();
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Discord discord = new Discord();
    private Dashboard dashboard;
    private PacketListener packets;
    private MlModel model;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        load();
        Bukkit.getPluginManager().registerEvents(new CombatListener(this), this);
        Bukkit.getOnlinePlayers().forEach(this::track);
        packets = new PacketListener(this);
        PacketEvents.getAPI().getEventManager().registerListener(packets);
        startDashboard();

        Bukkit.getScheduler().runTaskTimer(this, () -> {
            long now = System.currentTimeMillis();
            boolean overloaded = Bukkit.getAverageTickTime() > getConfig().getDouble("skip-if-mspt-above");
            for (Player p : Bukkit.getOnlinePlayers()) {
                PlayerData d = data.get(p.getUniqueId());
                if (d == null) continue;
                d.history.add(now, p.getBoundingBox());
                refresh(p, d);
                if (overloaded) d.lagUntil = now + 1000;
            }
        }, 1, 1);
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            violations.decay(getConfig().getDouble("vl-decay-per-second"));
            snapshot();
        }, 20, 20);
    }

    @Override
    public void onDisable() {
        if (packets != null) PacketEvents.getAPI().getEventManager().unregisterListener(packets);
        if (dashboard != null) dashboard.stop();
        io.shutdown();
        try { io.awaitTermination(3, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private void load() {
        settings = Settings.load(getConfig());
        try {
            model = MlModel.load(getDataFolder().toPath().resolve("model.properties"));
        } catch (IOException | RuntimeException e) {
            model = null;
            getLogger().warning("Không nạp được model: " + e.getMessage());
        }
    }

    private void startDashboard() {
        if (!getConfig().getBoolean("dashboard.enabled")) return;
        String token = getConfig().getString("dashboard.token", "");
        if (token.isBlank()) {
            token = UUID.randomUUID().toString();
            getConfig().set("dashboard.token", token);
            saveConfig();
        }
        try {
            dashboard = new Dashboard(getConfig().getString("dashboard.bind"), getConfig().getInt("dashboard.port"),
                    token, () -> stateJson, (check, on) -> Bukkit.getScheduler().runTask(this, () -> {
                        if (!settings.checks().containsKey(check)) return;
                        getConfig().set("checks." + check + ".enabled", on);
                        saveConfig();
                        settings = Settings.load(getConfig());
                        snapshot();
                    }));
        } catch (IOException e) {
            getLogger().warning("Dashboard lỗi: " + e.getMessage());
        }
    }

    void track(Player p) {
        PlayerData d = new PlayerData();
        d.lagUntil = System.currentTimeMillis() + 3000;
        data.put(p.getUniqueId(), d);
        violations.get(p.getUniqueId()).name = p.getName();
        refresh(p, d);
    }

    void untrack(Player p) { data.remove(p.getUniqueId()); recording.remove(p.getUniqueId()); }

    void refresh(Player p, PlayerData d) {
        GameMode m = p.getGameMode();
        d.ping = p.getPing();
        d.exempt = p.hasPermission("astrax.bypass") || p.isInsideVehicle() || p.isGliding()
                || m == GameMode.CREATIVE || m == GameMode.SPECTATOR
                || d.ping > getConfig().getInt("skip-if-ping-above")
                || p.getName().startsWith(".");   // Bedrock qua Floodgate (tiền tố mặc định)
    }

    /** Ghi dữ liệu huấn luyện và chấm điểm ML (tối đa 1 lần / 2 giây). */
    void evaluateMl(Player p, PlayerData d) {
        long now = System.currentTimeMillis();
        if (now - lastMl.getOrDefault(p.getUniqueId(), 0L) < 2000) return;
        double[] x = d.rotation.features();
        if (x == null) return;
        lastMl.put(p.getUniqueId(), now);
        String label = recording.get(p.getUniqueId());
        if (label != null) {
            StringBuilder row = new StringBuilder(p.getUniqueId() + "," + label + "," + d.ping);
            for (double v : x) row.append(',').append(v);
            append("dataset.csv", row.toString());
        }
        if (model != null) {
            double score = model.score(x);
            if (score >= model.threshold()) flag(p.getUniqueId(), "ml", String.format("score=%.2f", score));
        }
    }

    private void append(String file, String line) {
        Path path = getDataFolder().toPath().resolve(file);
        io.execute(() -> {
            try {
                Files.writeString(path, line + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                getLogger().warning("Ghi " + file + " lỗi: " + e.getMessage());
            }
        });
    }

    /** Gọi được từ mọi luồng. */
    void flag(UUID id, String check, String info) {
        if (!isEnabled()) return;
        if (!Bukkit.isPrimaryThread()) {
            Bukkit.getScheduler().runTask(this, () -> flag(id, check, info));
            return;
        }
        var cfg = settings.checks().get(check);
        Player p = Bukkit.getPlayer(id);
        if (p != null) for (UUID u : debuggers) {
            Player staff = Bukkit.getPlayer(u);
            if (staff != null) staff.sendMessage("[debug] " + p.getName() + " " + check + " " + info);
        }
        if (cfg == null || !cfg.enabled() || p == null || !violations.add(id, check, cfg.buffer())) return;
        var r = violations.get(id);
        r.name = p.getName();
        stats.merge(check, 1, Integer::sum);
        String entry = Instant.now() + " " + check + " " + info;
        r.history.addLast(entry);
        while (r.history.size() > 30) r.history.removeFirst();

        Map<String, Object> ev = new LinkedHashMap<>();
        ev.put("time", Instant.now().toString());
        ev.put("uuid", id.toString());
        ev.put("name", p.getName());
        ev.put("check", check);
        ev.put("info", info);
        ev.put("ping", p.getPing());
        ev.put("mspt", Bukkit.getAverageTickTime());
        ev.put("yaw", p.getLocation().getYaw());
        ev.put("pitch", p.getLocation().getPitch());
        ev.put("vl", r.vl);
        PlayerData d = data.get(id);
        if (d == null) return;
        var verdict = Consensus.evaluate(r.vl, Consensus.quality(p.getPing(), d.recentLags()));
        String caseId = id.toString().substring(0, 8) + "-" + System.currentTimeMillis();
        ev.put("session", d.session);
        ev.put("category", ViolationManager.category(check));
        ev.put("verdict", verdict);
        ev.put("modelVersion", model == null ? "none" : Integer.toHexString(model.hashWeights()));
        long nowMs = System.currentTimeMillis();
        if (nowMs - d.lastDump > 10_000) {
            d.lastDump = nowMs;
            ev.put("replay", "replay/" + caseId + ".json");
            Map<String, Object> replay = new LinkedHashMap<>(ev);
            replay.put("vl", Map.copyOf(r.vl));
            replay.put("events", d.timeline.copy());
            Path file = getDataFolder().toPath().resolve("replay").resolve(caseId + ".json");
            io.execute(() -> {
                try {
                    Files.createDirectories(file.getParent());
                    Files.writeString(file, new Gson().toJson(replay));
                } catch (IOException e) {
                    getLogger().warning("Ghi replay lỗi: " + e.getMessage());
                }
            });
        }
        append("evidence.jsonl", new Gson().toJson(ev));

        String msg = String.format("[AstraxAnti] %s %s tổng VL=%.1f (%s, ping %d)",
                p.getName(), check, ViolationManager.total(r), info, p.getPing());
        Bukkit.broadcast(Component.text(msg), "astrax.alerts");

        var c = getConfig();
        Level level = ViolationManager.meets(r, c.getInt("punish.min-categories"), c.getDouble("punish.min-vl")) ? Level.PUNISH
                : ViolationManager.meets(r, c.getInt("review.min-categories"), c.getDouble("review.min-vl")) ? Level.REVIEW
                : Level.INFO;
        if (level == Level.PUNISH && verdict.quality() < 0.7) level = Level.REVIEW;
        if (level.ordinal() > r.level.ordinal()) {
            r.level = level;
            discord.send(c.getString("discord.webhook"), id.toString(), c.getLong("discord.min-seconds-between"),
                    "**Cần xem xét: " + p.getName() + "** (" + level + ", " + verdict.label() + ", tin cậy " + String.format("%.2f", verdict.confidence()) + ")\nVL: " + r.vl
                            + "\nLịch sử:\n" + String.join("\n", r.history.stream().skip(Math.max(0, r.history.size() - 5)).toList()));
            if (level == Level.PUNISH && c.getBoolean("punish.auto")) punish(p.getName());
        }
    }

    private void punish(String name) {
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(),
                getConfig().getString("punish.command").replace("%player%", name));
    }

    private void snapshot() {
        List<Object> players = new ArrayList<>();
        for (var r : violations.all().values())
            if (ViolationManager.total(r) > 0)
                players.add(Map.of("name", r.name, "level", r.level.name(), "vl", r.vl, "history", List.copyOf(r.history)));
        Map<String, Boolean> checks = new TreeMap<>();
        settings.checks().forEach((k, v) -> checks.put(k, v.enabled()));
        stateJson = new Gson().toJson(Map.of("players", players, "stats", stats, "checks", checks));
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        String sub = a.length == 0 ? "" : a[0].toLowerCase(Locale.ROOT);
        if (sub.equals("reload")) { reloadConfig(); load(); s.sendMessage("Đã tải lại."); return true; }
        if (sub.equals("review")) {
            violations.all().values().stream().filter(r -> r.level != Level.INFO)
                    .forEach(r -> s.sendMessage(r.name + " " + r.level + " " + r.vl));
            s.sendMessage("Hết danh sách.");
            return true;
        }
        if (sub.equals("debug") && s instanceof Player me) {
            if (!debuggers.remove(me.getUniqueId())) debuggers.add(me.getUniqueId());
            s.sendMessage("Debug: " + (debuggers.contains(me.getUniqueId()) ? "bật" : "tắt"));
            return true;
        }
        if (a.length < 2) return false;
        Player p = Bukkit.getPlayerExact(a[1]);
        if (p == null) { s.sendMessage("Người chơi không online."); return true; }
        var r = violations.get(p.getUniqueId());
        switch (sub) {
            case "status" -> {
                PlayerData d = data.get(p.getUniqueId());
                if (d == null) break;
                refresh(p, d);
                s.sendMessage(p.getName() + " miễn kiểm tra=" + d.exempt + " gamemode=" + p.getGameMode()
                        + " bypass=" + p.hasPermission("astrax.bypass") + " ping=" + p.getPing()
                        + " mspt=" + String.format("%.1f", Bukkit.getAverageTickTime()));
            }
            case "vl" -> { s.sendMessage(r.vl.toString()); r.history.forEach(s::sendMessage); }
            case "ban" -> punish(p.getName());
            case "clear" -> { r.vl.clear(); r.buffer.clear(); r.level = Level.INFO; }
            case "record" -> {
                String mode = a.length > 2 ? a[2].toLowerCase(Locale.ROOT) : "";
                if (mode.equals("legit") || mode.equals("cheat")) recording.put(p.getUniqueId(), mode);
                else recording.remove(p.getUniqueId());
                s.sendMessage("Ghi dữ liệu: " + recording.getOrDefault(p.getUniqueId(), "tắt"));
            }
            default -> { return false; }
        }
        return true;
    }
}
