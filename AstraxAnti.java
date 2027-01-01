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
    private PunishmentService punishService;
    ProbeService probes;
    private final Set<UUID> muted = new HashSet<>();
    private final Map<String, Long> lastAlert = new HashMap<>();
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
        punishService = new PunishmentService(this);
        probes = new ProbeService(this);
        Bukkit.getPluginManager().registerEvents(probes, this);
        Bukkit.getScheduler().runTaskTimer(this, this::autoProbe, 40, 20);
        Bukkit.getScheduler().runTaskTimer(this, () -> punishService.tick(), 1200, 1200);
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
                checkMovement(p, d, now);
            }
        }, 1, 1);
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            violations.decay(getConfig().getDouble("vl-decay-per-second"));
            snapshot();
        }, 20, 20);
    }

    private void checkMovement(Player p, PlayerData d, long now) {
        var at = p.getLocation();
        double dx = at.getX() - d.lastX, dz = at.getZ() - d.lastZ;
        d.lastX = at.getX();
        d.lastZ = at.getZ();
        boolean eligible = !d.exempt && now >= d.lagUntil && now >= d.moveExemptUntil
                && p.isSprinting() && !p.isFlying() && !p.isSwimming() && !p.isInWater();
        if (eligible) {
            String below = at.getBlock().getRelative(org.bukkit.block.BlockFace.DOWN).getType().name();
            eligible = !below.contains("ICE") && !below.contains("SLIME");   // trơn: quán tính dài
        }
        if (d.movement.tick(dx, dz, at.getYaw(), eligible))
            flag(p.getUniqueId(), "move-fix", "chạy lệch hướng nhìn");
    }

    /** Đặt bẫy ngẫu nhiên cho người đang giao tranh. */
    private void autoProbe() {
        var check = settings.checks().get("trap");
        if (!getConfig().getBoolean("probe.enabled") || check == null || !check.enabled()) return;
        long now = System.currentTimeMillis();
        long every = getConfig().getLong("probe.interval-seconds", 15) * 1000;
        for (Player p : Bukkit.getOnlinePlayers()) {
            PlayerData d = data.get(p.getUniqueId());
            if (d == null || d.exempt || now < d.lagUntil || now - d.lastAttack > 5000) continue;
            if (now - d.lastProbe < every || Math.random() > 0.5) continue;
            if (probes.spawn(p)) d.lastProbe = now;
        }
    }

    @Override
    public void onDisable() {
        if (probes != null) probes.clear();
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
        // ping nhảy mạnh = mạng không ổn định: ngưng phán xét 3 giây
        if (d.lastPing >= 0 && Math.abs(d.ping - d.lastPing) > 100) {
            d.lagUntil = System.currentTimeMillis() + 3000;
            d.lags.add(System.currentTimeMillis());
        }
        d.lastPing = d.ping;
        d.exempt = p.hasPermission("astrax.bypass") || p.isInsideVehicle() || p.isGliding()
                || m == GameMode.CREATIVE || m == GameMode.SPECTATOR
                || d.ping > getConfig().getInt("skip-if-ping-above")
                || getConfig().getStringList("exempt.worlds").contains(p.getWorld().getName())
                || getConfig().getStringList("exempt.names").contains(p.getName())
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

    void append(String file, String line) {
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
        if (p != null && p.hasPermission("astrax.bypass." + check)) return;
        if (cfg == null || !cfg.enabled() || p == null || !violations.add(id, check, cfg.buffer())) return;
        var r = violations.get(id);
        r.name = p.getName();
        stats.merge(check, 1, Integer::sum);
        punishService.history.flag(id, check, System.currentTimeMillis());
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

        long cooldown = getConfig().getLong("alerts.cooldown-seconds") * 1000;
        if (System.currentTimeMillis() - lastAlert.getOrDefault(id + check, 0L) >= cooldown) {
            lastAlert.put(id + check, System.currentTimeMillis());
            announce(getConfig().getString("alerts.format", "%player% %check% (%info%)")
                    .replace("%player%", p.getName())
                    .replace("%check%", check)
                    .replace("%count%", String.valueOf(punishService.counts(id).getOrDefault(check, 0)))
                    .replace("%vl%", String.format("%.1f", ViolationManager.total(r)))
                    .replace("%ping%", String.valueOf(p.getPing()))
                    .replace("%info%", info));
        }

        var c = getConfig();
        Level level = ViolationManager.meets(r, 3, 15) ? Level.PUNISH
                : ViolationManager.meets(r, c.getInt("review.min-categories"), c.getDouble("review.min-vl")) ? Level.REVIEW
                : Level.INFO;
        if (level == Level.PUNISH && verdict.quality() < 0.7) level = Level.REVIEW;
        if (level.ordinal() > r.level.ordinal()) {
            r.level = level;
            discord.send(c.getString("discord.webhook"), id.toString(), c.getLong("discord.min-seconds-between"),
                    "**Cần xem xét: " + p.getName() + "** (" + level + ", " + verdict.label() + ", tin cậy " + String.format("%.2f", verdict.confidence()) + ")\nVL: " + r.vl
                            + "\nLịch sử:\n" + String.join("\n", r.history.stream().skip(Math.max(0, r.history.size() - 5)).toList()));
        }
        punishService.evaluate(p, verdict.quality());
    }

    void clearViolations(UUID id) {
        var r = violations.get(id);
        r.vl.clear();
        r.buffer.clear();
        r.level = Level.INFO;
    }

    void announce(String message) {
        String text = message.startsWith("&3&lASTRAX") ? message : "&3&lASTRAX &8» &7" + message;
        getLogger().info(Text.plain(text));
        for (Player staff : Bukkit.getOnlinePlayers())
            if (staff.hasPermission("astrax.alerts") && !muted.contains(staff.getUniqueId()))
                staff.sendMessage(Text.of(text));
    }

    void notifyDiscord(String message) {
        discord.send(getConfig().getString("discord.webhook"), "punish", 2, message);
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
    public List<String> onTabComplete(CommandSender s, Command cmd, String alias, String[] a) {
        if (a.length == 1)
            return List.of("help", "reload", "alerts", "debug", "review", "top", "banwave", "info", "vl", "status", "ban", "clear", "record", "probe")
                    .stream().filter(x -> x.startsWith(a[0].toLowerCase(Locale.ROOT))).toList();
        return null; // gợi ý tên người chơi
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        String sub = a.length == 0 ? "" : a[0].toLowerCase(Locale.ROOT);
        if (sub.equals("reload")) { reloadConfig(); load(); punishService.reload(); s.sendMessage("Đã tải lại."); return true; }
        if (sub.isEmpty() || sub.equals("help")) {
            s.sendMessage(Text.of("&3&lASTRAX ANTICHEAT &8— &7lệnh"));
            s.sendMessage(Text.of("&b/astrax &freload | alerts | debug | review | top | banwave [run|remove <tên>]"));
            s.sendMessage(Text.of("&b/astrax &finfo|vl|status|probe|ban|clear <tên> | record <tên> legit|cheat|off"));
            return true;
        }
        if (sub.equals("alerts") && s instanceof Player me) {
            if (!muted.remove(me.getUniqueId())) muted.add(me.getUniqueId());
            s.sendMessage("Cảnh báo: " + (muted.contains(me.getUniqueId()) ? "tắt" : "bật"));
            return true;
        }
        if (sub.equals("top")) {
            violations.all().values().stream().filter(r -> ViolationManager.total(r) > 0)
                    .sorted((x, y) -> Double.compare(ViolationManager.total(y), ViolationManager.total(x))).limit(10)
                    .forEach(r -> s.sendMessage(r.name + " VL=" + String.format("%.1f", ViolationManager.total(r))));
            s.sendMessage("Hết danh sách.");
            return true;
        }
        if (sub.equals("banwave")) {
            if (a.length == 2 && a[1].equalsIgnoreCase("run")) s.sendMessage("Đã xử lý " + punishService.runWave());
            else if (a.length == 3 && a[1].equalsIgnoreCase("remove"))
                s.sendMessage(punishService.unqueue(a[2]) ? "Đã bỏ khỏi hàng đợi." : "Không có trong hàng đợi.");
            else s.sendMessage("Đang chờ ban: " + punishService.waiting());
            return true;
        }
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
            case "info" -> {
                PlayerData d = data.get(p.getUniqueId());
                if (d == null) break;
                var v = Consensus.evaluate(r.vl, Consensus.quality(p.getPing(), d.recentLags()));
                Map<String, Integer> counts = punishService.counts(p.getUniqueId());
                int total = counts.values().stream().mapToInt(Integer::intValue).sum();
                s.sendMessage(Text.of("&3&lASTRAX &8» &f" + p.getName() + " &7nghi ngờ &c" + Math.round(v.confidence() * 100) + "% &8(" + v.label() + ")"));
                s.sendMessage("Đòn đánh=" + d.hits + " vung tay=" + d.swings + " trúng="
                        + (d.swings == 0 ? 0 : Math.min(100, d.hits * 100 / d.swings)) + "%");
                s.sendMessage("Số lần vi phạm=" + total + " " + counts
                        + (d.hits == 0 ? "" : String.format(" (%.1f lần/100 đòn)", total * 100.0 / d.hits)));
                s.sendMessage("Đã bị phạt: " + punishService.count(p.getUniqueId()));
            }
            case "status" -> {
                PlayerData d = data.get(p.getUniqueId());
                if (d == null) break;
                refresh(p, d);
                s.sendMessage(p.getName() + " miễn kiểm tra=" + d.exempt + " gamemode=" + p.getGameMode()
                        + " bypass=" + p.hasPermission("astrax.bypass") + " ping=" + p.getPing()
                        + " mspt=" + String.format("%.1f", Bukkit.getAverageTickTime()));
            }
            case "vl" -> { s.sendMessage(r.vl.toString()); r.history.forEach(s::sendMessage); }
            case "ban" -> punishService.manualBan(p);
            case "probe" -> s.sendMessage(probes.spawn(p) ? "Đã đặt bẫy sau lưng " + p.getName() : "Không đặt được bẫy.");
            case "clear" -> { punishService.reset(p.getUniqueId()); r.vl.clear(); r.buffer.clear(); r.level = Level.INFO; }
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
