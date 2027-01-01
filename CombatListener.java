package vn.astrax.anti;

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.*;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

final class CombatListener implements Listener {
    private final AstraxAnti plugin;
    CombatListener(AstraxAnti plugin) { this.plugin = plugin; }

    @EventHandler public void join(PlayerJoinEvent e) { plugin.track(e.getPlayer()); }
    @EventHandler public void quit(PlayerQuitEvent e) { plugin.untrack(e.getPlayer()); }
    @EventHandler public void teleport(PlayerTeleportEvent e) { pause(e.getPlayer()); }
    @EventHandler public void respawn(PlayerRespawnEvent e) { pause(e.getPlayer()); }
    @EventHandler public void world(PlayerChangedWorldEvent e) { pause(e.getPlayer()); }

    private void pause(Player p) {
        PlayerData d = plugin.data.get(p.getUniqueId());
        if (d == null) return;
        d.lagUntil = System.currentTimeMillis() + 1000;
        d.rotation.reset();
    }

    // bị đánh, bị đẩy: hướng bay không theo phím bấm
    @EventHandler public void hurt(org.bukkit.event.entity.EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p) shoved(p);
    }
    @EventHandler public void velocity(PlayerVelocityEvent e) { shoved(e.getPlayer()); }

    private void shoved(Player p) {
        PlayerData d = plugin.data.get(p.getUniqueId());
        if (d != null) d.moveExemptUntil = System.currentTimeMillis() + 1500;
    }

    @EventHandler
    public void attack(PrePlayerAttackEntityEvent e) {
        Player p = e.getPlayer();
        PlayerData d = plugin.data.get(p.getUniqueId());
        if (d != null && plugin.probes.hit(p, e.getAttacked())) {
            e.setCancelled(true);
            return;
        }
        if (d == null || !(e.getAttacked() instanceof LivingEntity target)) return;
        plugin.refresh(p, d);
        long now = System.currentTimeMillis();
        if (d.exempt || now < d.lagUntil) return;
        d.lastAttack = now;
        d.hits++;
        Settings s = plugin.settings;
        boolean bad = false;

        var inv = p.getOpenInventory().getType();
        if (p.isDead() || p.isSleeping()
                || (inv != InventoryType.CRAFTING && inv != InventoryType.CREATIVE))
            plugin.flag(p.getUniqueId(), "bad-state", "đánh khi " + inv);

        int tick = Bukkit.getCurrentTick();
        // client thật luôn vung tay khi đánh
        if (tick != d.lastTick) {
            if (!d.swung) plugin.flag(p.getUniqueId(), "no-swing", "đánh không vung tay");
            d.swung = false;
        }
        if (tick == d.lastTick && target.getEntityId() != d.lastTarget)
            plugin.flag(p.getUniqueId(), "multi-aura", "2 mục tiêu/tick");
        Vector look = target.getLocation().toVector().subtract(p.getLocation().toVector());
        double turn = Math.toDegrees(Math.atan2(-look.getX(), look.getZ()));
        if (target.getEntityId() != d.lastTarget && now - d.lastHit < 150
                && Math.abs(vn.astrax.anti.analysis.Stats.wrap((float) (turn - d.lastBearing))) > 45)
            plugin.flag(p.getUniqueId(), "switch-aura", "đổi mục tiêu góc rộng");
        d.lastBearing = turn;
        d.lastHit = now;
        d.lastTick = tick;
        d.lastTarget = target.getEntityId();

        // Bù trễ: quay lại hitbox mà người đánh đã thấy (ping + ~100ms nội suy)
        BoundingBox box = target.getBoundingBox();
        PlayerData td = target instanceof Player ? plugin.data.get(target.getUniqueId()) : null;
        if (td != null) box = td.history.around(now - d.ping - 100, 150, box);
        double slack = td != null ? 0.05 : Math.min(d.ping, 300) / 500.0;

        Vector eye = p.getEyeLocation().toVector();
        Vector near = new Vector(clamp(eye.getX(), box.getMinX(), box.getMaxX()),
                clamp(eye.getY(), box.getMinY(), box.getMaxY()),
                clamp(eye.getZ(), box.getMinZ(), box.getMaxZ()));
        double dist = eye.distance(near);
        if (dist > s.reachMax() + slack) {
            plugin.flag(p.getUniqueId(), "reach", String.format("%.2f ping=%d", dist, d.ping));
            bad = true;
        }
        // Silent aim: client cũ gửi đòn đánh trước góc xoay mới, nên xét cả góc của tick sau
        BoundingBox wide = box.clone().expand(s.expand() + slack);
        if (!wide.contains(eye) && wide.rayTrace(eye, p.getEyeLocation().getDirection(), 8) == null)
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (p.isOnline() && wide.rayTrace(p.getEyeLocation().toVector(),
                        p.getEyeLocation().getDirection(), 8) == null)
                    plugin.flag(p.getUniqueId(), "silent-aim", "tia nhìn trượt hitbox");
            });

        if (!p.hasLineOfSight(target) && hidden(p, box)) {
            plugin.flag(p.getUniqueId(), "wall-hit", "bị che khuất");
            bad = true;
        }
        Location from = p.getEyeLocation();
        Vector aimAt = box.getCenter().subtract(eye);
        d.timeline.add(new vn.astrax.anti.analysis.Timeline.Event(now, "hit", from.getYaw(), from.getPitch(),
                Math.toDegrees(Math.atan2(-aimAt.getX(), aimAt.getZ())), dist, target.getEntityId(), d.ping));
        Vector to = box.getCenter().subtract(eye);
        if (Math.hypot(to.getX(), to.getZ()) > 1) {
            double bearing = Math.toDegrees(Math.atan2(-to.getX(), to.getZ()));
            if (d.aim.sample(target.getEntityId(), bearing, from.getYaw(), s.lockMean(), s.lockStd()))
                plugin.flag(p.getUniqueId(), "aim-lock", String.format("err=%.2f", d.aim.meanError()));
        }
        plugin.evaluateMl(p, d);
        if (bad && plugin.getConfig().getBoolean("cancel-hits")) e.setCancelled(true);
    }

    /** Chỉ coi là xuyên tường khi chân, giữa và đỉnh hitbox đều bị khối che. */
    private static boolean hidden(Player p, BoundingBox box) {
        Location eye = p.getEyeLocation();
        double x = (box.getMinX() + box.getMaxX()) / 2, z = (box.getMinZ() + box.getMaxZ()) / 2;
        for (double y : new double[]{box.getMinY() + 0.1, (box.getMinY() + box.getMaxY()) / 2, box.getMaxY() - 0.1}) {
            Vector to = new Vector(x, y, z).subtract(eye.toVector());
            double length = to.length();
            if (length < 0.5 || p.getWorld().rayTraceBlocks(eye, to.normalize(), length,
                    FluidCollisionMode.NEVER, true) == null) return false;
        }
        return true;
    }

    private static double clamp(double v, double a, double b) { return Math.max(a, Math.min(v, b)); }
}
