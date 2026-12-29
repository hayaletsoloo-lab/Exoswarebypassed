package ru.levin.util.move;

import lombok.experimental.UtilityClass;
import net.minecraft.network.packet.Packet;
import ru.levin.manager.IMinecraft;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@UtilityClass
public class NetworkUtils implements IMinecraft {
    private boolean sendingSilent = false;
    private final Map<Class<?>, Long> lastSentTimes = new ConcurrentHashMap<>();

    public void sendSilentPacket(Packet<?> packet) {
        if (packet == null || mc.player == null || mc.player.networkHandler == null) {
            return;
        }
        try {
            sendingSilent = true;
            mc.player.networkHandler.sendPacket(packet);
        } finally {
            sendingSilent = false;
        }
    }

    public void sendPacket(Packet<?> packet) {
        if (packet == null || mc.player == null || mc.player.networkHandler == null) {
            return;
        }
        mc.player.networkHandler.sendPacket(packet);
    }

    public void sendSafePacket(Packet<?> packet, boolean silent) {
        if (silent) {
            sendSilentPacket(packet);
        } else {
            sendPacket(packet);
        }
    }

    public boolean sendThrottledPacket(Packet<?> packet, long minIntervalMs, boolean silent) {
        if (packet == null || mc.player == null || mc.player.networkHandler == null) {
            return false;
        }
        long now = System.currentTimeMillis();
        Class<?> type = packet.getClass();
        Long last = lastSentTimes.get(type);
        if (last != null && (now - last) < Math.max(0L, minIntervalMs)) {
            return false;
        }
        lastSentTimes.put(type, now);
        sendSafePacket(packet, silent);
        return true;
    }

    public boolean isSendingSilent() {
        return sendingSilent;
    }
}
