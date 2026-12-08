package ru.levin.modules.misc;

import net.minecraft.entity.player.PlayerEntity;
import ru.levin.events.Event;
import ru.levin.events.impl.EventUpdate;
import ru.levin.manager.ClientManager;
import ru.levin.manager.Manager;
import ru.levin.modules.Function;
import ru.levin.modules.FunctionAnnotation;
import ru.levin.modules.Type;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@FunctionAnnotation(name = "Globals", type = Type.Misc)
public class Globals extends Function {
    private final int port = 13599;
    private String playerName;

    public final Map<UUID, Boolean> isClientUserCache = new ConcurrentHashMap<>();

    public Globals() {
        addSettings();
    }

    @Override
    public void onEnable() {
        super.onEnable();
        isClientUserCache.clear();

        if (mc.player != null) {
            playerName = mc.player.getGameProfile().getName();
            ClientManager.message("[Globals] ClientAPI включён");
        }
    }

    @Override
    public void onDisable() {
        super.onDisable();
        clear();
        ClientManager.message("[Globals] ClientAPI выключен");
    }

    @Override
    public void onEvent(Event event) {
        if (!(event instanceof EventUpdate)) return;
        if (mc.player == null) return;

        if (mc.player.age % 30 == 0) {
            Set<UUID> active = ConcurrentHashMap.newKeySet();

            for (PlayerEntity player : Manager.SYNC_MANAGER.getPlayers()) {
                if (player == null) continue;
                UUID uuid = player.getUuid();
                active.add(uuid);
            }

            isClientUserCache.keySet().removeIf(uuid -> !active.contains(uuid));
        }
    }

    public void clear() {
        removePlayer();
        isClientUserCache.clear();
    }
    
    private void removePlayer() {
        playerName = null;
    }
}
