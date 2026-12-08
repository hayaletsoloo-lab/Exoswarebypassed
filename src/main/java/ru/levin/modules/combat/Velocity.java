package ru.levin.modules.combat;

import net.minecraft.network.packet.s2c.play.EntityVelocityUpdateS2CPacket;
import ru.levin.events.Event;
import ru.levin.events.impl.EventPacket;
import ru.levin.modules.Function;
import ru.levin.modules.FunctionAnnotation;
import ru.levin.modules.Type;
import ru.levin.modules.setting.ModeSetting;

@FunctionAnnotation(name = "Velocity", keywords = {"AKB", "AntiKnockBack"}, type = Type.Combat, desc = "Отключает отбрасывание")
public class Velocity extends Function {
    public ModeSetting mode = new ModeSetting("Тип", "JumpReset", "JumpReset", "Cancel");

    @Override
    public void onEvent(Event event) {
        if (mc.player == null || mc.world == null) return;

        if (event instanceof EventPacket eventPacket) {
            if (eventPacket.getPacket() instanceof EntityVelocityUpdateS2CPacket velocityPacket) {
                if (velocityPacket.getEntityId() != mc.player.getId()) return;

                if (mode.is("Cancel")) {
                    eventPacket.setCancel(true);
                } else if (mode.is("JumpReset")) {
                    if (mc.player.isOnGround()
                            && !mc.player.isTouchingWater()
                            && !mc.player.isInLava()
                            && !mc.player.isClimbing()
                            && !mc.player.isUsingItem()) {
                        mc.player.jump();
                    }
                }
            }
        }
    }
}
