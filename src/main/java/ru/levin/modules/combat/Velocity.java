package ru.levin.modules.combat;

import net.minecraft.network.packet.s2c.play.EntityVelocityUpdateS2CPacket;
import ru.levin.events.Event;
import ru.levin.events.impl.EventPacket;
import ru.levin.events.impl.EventUpdate;
import ru.levin.modules.Function;
import ru.levin.modules.FunctionAnnotation;
import ru.levin.modules.Type;

@FunctionAnnotation(
    name = "Velocity",
    keywords = {"AKB", "AntiKnockBack", "JumpReset"},
    type = Type.Combat,
    desc = "Velocity gelince yere değer değmez zıpla"
)
public class Velocity extends Function {

    private boolean pendingJump = false;

    @Override
    public void onDisable() {
        pendingJump = false;
        super.onDisable();
    }

    @Override
    public void onEvent(Event event) {
        if (mc.player == null || mc.world == null) return;

        if (event instanceof EventPacket eventPacket) {
            if (eventPacket.isReceivePacket()
                    && eventPacket.getPacket() instanceof EntityVelocityUpdateS2CPacket packet) {
                if (packet.getEntityId() == mc.player.getId()) {
                    pendingJump = true;
                }
            }
            return;
        }

        if (event instanceof EventUpdate) {
            if (pendingJump && mc.player.isOnGround()
                    && !mc.player.isTouchingWater()
                    && !mc.player.isInLava()
                    && !mc.player.isClimbing()
                    && !mc.player.hasVehicle()) {
                mc.player.jump();
                pendingJump = false;
            }
        }
    }
}
