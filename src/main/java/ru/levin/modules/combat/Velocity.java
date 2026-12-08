package ru.levin.modules.combat;

import net.minecraft.network.packet.s2c.play.EntityVelocityUpdateS2CPacket;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import ru.levin.events.Event;
import ru.levin.events.impl.EventPacket;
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
    desc = "Geri tepmeyi daha erken ve kontrollu jump reset ile dengeler"
)
public class Velocity extends Function {

    public ModeSetting mode = new ModeSetting("Тип", "SmartJump", "SmartJump", "JumpReset", "Cancel");
    public SliderSetting jumpChance = new SliderSetting("Шанс прыжка", 90.0f, 10.0f, 100.0f, 5.0f);
    public SliderSetting dampFactor = new SliderSetting("Смягчение", 0.85f, 0.50f, 1.0f, 0.05f);
    public BooleanSetting onlySprint = new BooleanSetting("Только при спринте", false);

    private boolean pendingJump = false;
    private int velocityTicksLeft = 0;

    @Override
    public void onDisable() {
        pendingJump = false;
        velocityTicksLeft = 0;
        super.onDisable();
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
            && (!onlySprint.isEnabled() || mc.player.isSprinting());
    }

    @Override
    public void onEvent(Event event) {
        if (mc.player == null || mc.world == null) {
            return;
        }

        if (event instanceof EventPacket eventPacket) {
            if (eventPacket.getPacket() instanceof EntityVelocityUpdateS2CPacket packet) {
                if (packet.getEntityId() != mc.player.getId()) {
                    return;
                }

                if (mode.is("Cancel")) {
                    eventPacket.setCancel(true);
                    return;
                }

                if (canPerformJump()) {
                    double roll = ThreadLocalRandom.current().nextDouble(0.0, 100.0);
                    if (roll <= jumpChance.getValue()) {
                        pendingJump = true;
                        velocityTicksLeft = mode.is("SmartJump") ? 2 : 1;
                    }
                }
            }
        }

        // Projenizdeki tick/hareket event sinifina gore bu blogu baglayin:
        if (event.isCancelable()) {
            if (pendingJump && canPerformJump()) {
                mc.player.jump();
                pendingJump = false;
            }

            if (mode.is("SmartJump") && velocityTicksLeft > 0) {
                Vec3d vel = mc.player.getVelocity();
                double factor = MathHelper.clamp(dampFactor.getValue(), 0.50, 1.0);
                mc.player.setVelocity(vel.x * factor, vel.y, vel.z * factor);
                velocityTicksLeft--;
            }
        }
    }
}
