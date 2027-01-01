package vn.astrax.anti;

import com.destroystokyo.paper.event.player.PlayerUseUnknownEntityEvent;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.*;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/** Bot bẫy: người chơi giả tí hon, chỉ tồn tại bằng gói tin gửi cho đúng người bị kiểm tra. */
final class ProbeService implements Listener {
    private static final class Bot {
        final int id = ThreadLocalRandom.current().nextInt(1_000_000_000, 2_000_000_000);
        final UUID uuid = UUID.randomUUID();
        final double side = ThreadLocalRandom.current().nextBoolean() ? 1 : -1;
        int age;
        boolean hit;
    }

    private final AstraxAnti plugin;
    private final Map<UUID, Bot> bots = new HashMap<>();   // chủ bẫy -> bot

    ProbeService(AstraxAnti plugin) { this.plugin = plugin; }

    boolean spawn(Player p) {
        if (bots.containsKey(p.getUniqueId())) return false;
        Bot bot = new Bot();
        String name = "x" + bot.uuid.toString().replace("-", "").substring(0, 7);
        var info = new WrapperPlayServerPlayerInfoUpdate.PlayerInfo(new UserProfile(bot.uuid, name), false, 0,
                com.github.retrooper.packetevents.protocol.player.GameMode.SURVIVAL, null, null);
        send(p, new WrapperPlayServerPlayerInfoUpdate(
                WrapperPlayServerPlayerInfoUpdate.Action.ADD_PLAYER, List.of(info)));
        Vector3d at = position(p, bot);
        float yaw = p.getLocation().getYaw();
        send(p, new WrapperPlayServerSpawnEntity(bot.id, Optional.of(bot.uuid), EntityTypes.PLAYER, at,
                0f, yaw, yaw, 0, Optional.of(new Vector3d(0, 0, 0))));
        double scale = plugin.getConfig().getDouble("probe.scale");
        send(p, new WrapperPlayServerUpdateAttributes(bot.id, List.of(
                new WrapperPlayServerUpdateAttributes.Property(Attributes.SCALE, scale, new ArrayList<>()))));
        bots.put(p.getUniqueId(), bot);
        Bukkit.getScheduler().runTaskLater(plugin, () -> move(p, bot), 2);
        return true;
    }

    /** Luôn ở phía sau, đảo qua lại: người chơi thật không nhìn thấy nếu không quay lại. */
    private Vector3d position(Player p, Bot bot) {
        Location at = p.getLocation();
        double swing = bot.side * (25 + 20 * Math.sin(bot.age / 5.0));
        double yaw = Math.toRadians(at.getYaw() + 180 + swing);
        double distance = plugin.getConfig().getDouble("probe.distance");
        return new Vector3d(at.getX() - Math.sin(yaw) * distance, at.getY() + 0.3,
                at.getZ() + Math.cos(yaw) * distance);
    }

    private void move(Player p, Bot bot) {
        if (bots.get(p.getUniqueId()) != bot) return;
        bot.age += 2;
        if (!p.isOnline() || bot.age >= plugin.getConfig().getLong("probe.lifetime-ticks")) {
            remove(p);
            return;
        }
        send(p, new WrapperPlayServerEntityTeleport(bot.id, position(p, bot), p.getLocation().getYaw(), 0f, false));
        Bukkit.getScheduler().runTaskLater(plugin, () -> move(p, bot), 2);
    }

    @EventHandler
    public void attack(PlayerUseUnknownEntityEvent e) {
        Bot bot = bots.get(e.getPlayer().getUniqueId());
        if (bot == null || e.getEntityId() != bot.id || !e.isAttack() || bot.hit) return;
        bot.hit = true;   // mỗi bot chỉ tính một lần, spam click không cộng thêm
        plugin.flag(e.getPlayer().getUniqueId(), "trap", "đánh bot");
        remove(e.getPlayer());
    }

    @EventHandler
    public void quit(PlayerQuitEvent e) { bots.remove(e.getPlayer().getUniqueId()); }

    private void remove(Player p) {
        Bot bot = bots.remove(p.getUniqueId());
        if (bot == null || !p.isOnline()) return;
        send(p, new WrapperPlayServerDestroyEntities(bot.id));
        send(p, new WrapperPlayServerPlayerInfoRemove(bot.uuid));
    }

    void clear() {
        for (UUID id : List.copyOf(bots.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) remove(p);
        }
        bots.clear();
    }

    private static void send(Player p, PacketWrapper<?> packet) {
        PacketEvents.getAPI().getPlayerManager().sendPacket(p, packet);
    }
}
