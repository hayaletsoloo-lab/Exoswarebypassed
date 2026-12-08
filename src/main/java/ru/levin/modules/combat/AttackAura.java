package ru.levin.modules.combat;

import net.minecraft.network.packet.s2c.play.EntityVelocityUpdateS2CPacket;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import ru.levin.events.Event;
import ru.levin.events.impl.EventPacket;
import ru.levin.events.impl.EventUpdate;
import ru.levin.modules.Function;
import ru.levin.modules.FunctionAnnotation;
import ru.levin.modules.Type;
import ru.levin.modules.setting.BooleanSetting;
import ru.levin.modules.setting.ModeSetting;
import ru.levin.modules.setting.SliderSetting;

import java.util.concurrent.ThreadLocalRandom;

@FunctionAnnotation(
    name = "Velocity",
    keywords = {"AKB", "AntiKnockBack", "JumpReset"},
    type = Type.Combat,
    desc = "Geri tepmeyi kontrollu jump reset ile dengeler"
)
public class Velocity extends Function {

    public ModeSetting mode = new ModeSetting("Тип", "SmartJump", "SmartJump", "JumpReset", "Cancel");
    public SliderSetting jumpChance = new SliderSetting("Шанс прыжка", 90.0, 10.0, 100.0, 5.0);
    public SliderSetting dampFactor = new SliderSetting("Смягчение", 0.85, 0.50, 1.0, 0.05);
    public BooleanSetting onlySprint = new BooleanSetting("Только при спринте", false);

    private boolean pendingJump = false;
    private int velocityTicksLeft = 0;

    @Override
    public void onDisable() {
        pendingJump = false;
        velocityTicksLeft = 0;
        super.onDisable();
    }

    // --- Kendi yardimci metotlarin ---

    private boolean isSprintOnlyEnabled() {
        return onlySprint.get();
    }

    private double getJumpChanceValue() {
        return MathHelper.clamp(jumpChance.get().doubleValue(), jumpChance.getMin(), jumpChance.getMax());
    }

    private double getDampFactorValue() {
        return MathHelper.clamp(dampFactor.get().doubleValue(), dampFactor.getMin(), dampFactor.getMax());
    }

    private boolean isTickEvent(Event event) {
        return event instanceof EventUpdate;
    }

    private boolean canPerformJump() {
        if (mc.player == null || mc.world == null) {
            return false;
        }
        return mc.player.isOnGround()
            && !mc.player.isTouchingWater()
            && !mc.player.isInLava()
            && !mc.player.isClimbing()
            && !mc.player.hasVehicle()
            && (!isSprintOnlyEnabled() || mc.player.isSprinting());
    }

    private void handleVelocityPacket(EntityVelocityUpdateS2CPacket packet, EventPacket eventPacket) {
        if (packet.getEntityId() != mc.player.getId()) {
            return;
        }

        if (mode.is("Cancel")) {
            eventPacket.setCancel(true);
            return;
        }

        if (canPerformJump()) {
            double roll = ThreadLocalRandom.current().nextDouble(0.0, 100.0);
            if (roll <= getJumpChanceValue()) {
                pendingJump = true;
                velocityTicksLeft = mode.is("SmartJump") ? 2 : 1;
            }
        }
    }

    private void applyJumpAndDamp() {
        if (pendingJump && canPerformJump()) {
            mc.player.jump();
            pendingJump = false;
        }

        if (mode.is("SmartJump") && velocityTicksLeft > 0) {
            Vec3d vel = mc.player.getVelocity();
            double factor = MathHelper.clamp(getDampFactorValue(), 0.50, 1.0);
            mc.player.setVelocity(vel.x * factor, vel.y, vel.z * factor);
            velocityTicksLeft--;
        }
    }

    @Override
    public void onEvent(Event event) {
        if (mc.player == null || mc.world == null) {
            return;
        }

        if (event instanceof EventPacket eventPacket) {
            if (eventPacket.isReceivePacket()
                && eventPacket.getPacket() instanceof EntityVelocityUpdateS2CPacket packet) {
                handleVelocityPacket(packet, eventPacket);
            }
            return;
        }

        if (isTickEvent(event)) {
            applyJumpAndDamp();
        }
    }
}
