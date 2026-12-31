package vn.astrax.anti;

import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerDigging;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerFlying;
import java.util.UUID;

final class PacketListener extends PacketListenerAbstract {
    private final AstraxAnti plugin;
    PacketListener(AstraxAnti plugin) { this.plugin = plugin; }

    @Override
    public void onPacketReceive(PacketReceiveEvent e) {
        UUID id = e.getUser().getUUID();
        if (id == null) return;
        PlayerData d = plugin.data.get(id);
        if (d == null) return;
        Settings s = plugin.settings;

        if (e.getPacketType() == PacketType.Play.Client.PLAYER_DIGGING) {
            DiggingAction a = new WrapperPlayClientPlayerDigging(e).getAction();
            if (a == DiggingAction.START_DIGGING) d.digging = true;
            if (a == DiggingAction.FINISHED_DIGGING || a == DiggingAction.CANCELLED_DIGGING) d.digging = false;
            return;
        }
        long now = System.currentTimeMillis();
        if (e.getPacketType() == PacketType.Play.Client.ANIMATION) {
            d.swung = true;
            if (!d.digging) d.swings++;
            if (d.exempt || d.digging || now < d.lagUntil || now - d.lastAttack > s.combatMs()) return;
            String info = d.clicks.click(System.nanoTime(), s.clickCv());
            if (info != null) plugin.flag(id, "autoclick", info);
            return;
        }
        if (!WrapperPlayClientPlayerFlying.isFlying(e.getPacketType())) return;

        // Khoảng trống dài giữa các gói = lag: tạm ngưng phán xét 1 giây
        if (d.lastPacket != 0 && now - d.lastPacket > 1500) { d.lagUntil = now + 1000; d.lags.add(now); }
        d.lastPacket = now;

        WrapperPlayClientPlayerFlying p = new WrapperPlayClientPlayerFlying(e);
        if (p.hasRotationChanged()) {
            d.yaw = p.getLocation().getYaw();
            d.pitch = p.getLocation().getPitch();
        }
        if (d.exempt || now < d.lagUntil) return;
        if (p.hasRotationChanged())
            d.timeline.add(new vn.astrax.anti.analysis.Timeline.Event(now, "rot", d.yaw, d.pitch, 0, 0, 0, d.ping));
        for (var f : d.rotation.accept(d.yaw, d.pitch, p.hasRotationChanged(),
                now - d.lastAttack < s.combatMs(), now - d.lastAttack < 150, s.snapAngle()))
            plugin.flag(id, f.check(), f.info());
    }
}
