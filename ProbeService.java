package vn.astrax.anti;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;

import java.util.*;

/** Bẫy KillAura: mục tiêu tàng hình sau lưng, chỉ người bị thử nhìn thấy (về mặt gói tin). */
final class ProbeService implements Listener {
    private final AstraxAnti plugin;
    private final Map<UUID, Zombie> probes = new HashMap<>();   // chủ bẫy -> thực thể

    ProbeService(AstraxAnti plugin) { this.plugin = plugin; }

    boolean spawn(Player p) {
        if (probes.containsKey(p.getUniqueId())) return false;
        Location at = p.getLocation();
        double yaw = Math.toRadians(at.getYaw());
        at.add(Math.sin(yaw) * 2.5, 0, -Math.cos(yaw) * 2.5);   // phía sau lưng
        Zombie probe = p.getWorld().spawn(at, Zombie.class, z -> {
            z.setVisibleByDefault(false);
            z.setInvisible(true);
            z.setAI(false);
            z.setSilent(true);
            z.setGravity(false);
            z.setCollidable(false);
            z.setPersistent(false);
            z.setCanPickupItems(false);
            z.setAdult();
            z.getEquipment().clear();
        });
        if (!probe.isValid()) return false;                      // plugin khác chặn spawn
        probes.put(p.getUniqueId(), probe);
        p.showEntity(plugin, probe);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            probe.remove();
            probes.remove(p.getUniqueId(), probe);
        }, Math.max(5, plugin.getConfig().getLong("probe.lifetime-ticks", 30)));
        return true;
    }

    /** true nếu thực thể bị đánh là bẫy (đòn đánh cần huỷ). */
    boolean hit(Player attacker, Entity target) {
        if (!probes.containsValue(target)) return false;
        if (target.equals(probes.get(attacker.getUniqueId())))
            plugin.flag(attacker.getUniqueId(), "trap", "đánh mục tiêu ảo sau lưng");
        return true;
    }

    @EventHandler
    public void damage(EntityDamageEvent e) {
        if (probes.containsValue(e.getEntity())) e.setCancelled(true);
    }

    void clear() {
        probes.values().forEach(Entity::remove);
        probes.clear();
    }
}
