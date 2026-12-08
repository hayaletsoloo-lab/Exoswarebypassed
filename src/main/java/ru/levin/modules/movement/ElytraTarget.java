package ru.levin.modules.movement;

import net.minecraft.entity.LivingEntity;
import net.minecraft.item.Items;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import ru.levin.events.Event;
import ru.levin.events.impl.EventUpdate;
import ru.levin.manager.Manager;
import ru.levin.modules.Function;
import ru.levin.modules.FunctionAnnotation;
import ru.levin.modules.Type;
import ru.levin.modules.setting.BooleanSetting;
import ru.levin.modules.setting.ModeSetting;
import ru.levin.modules.setting.SliderSetting;
import ru.levin.util.player.InventoryUtil;
import ru.levin.util.player.TimerUtil;

import java.util.Random;

@SuppressWarnings("All")
@FunctionAnnotation(name = "ElytraTarget", desc = "Elytra PvP target with behind-snap, overshoot and tremor", type = Type.Move)
public class ElytraTarget extends Function {

    public final ModeSetting mode = new ModeSetting("Тип", "Продвинутый", "Обычный", "Продвинутый");

    private final SliderSetting predict = new SliderSetting("Предикт", 2.2f, 0.2f, 5.0f, 0.1f);
    private final SliderSetting overshoot = new SliderSetting("Овершут", 0.65f, 0.0f, 2.5f, 0.05f, () -> mode.is("Продвинутый"));
    private final SliderSetting behindDistance = new SliderSetting("Дистанция за спину", 2.8f, 1.0f, 6.0f, 0.1f, () -> mode.is("Продвинутый"));
    private final SliderSetting snapHoldMs = new SliderSetting("Время снапа (мс)", 140f, 50f, 350f, 10f, () -> mode.is("Продвинутый"));

    private final BooleanSetting tremorOnTurn = new BooleanSetting("Тряска при повороте цели", true, () -> mode.is("Продвинутый"));
    private final SliderSetting tremorAmount = new SliderSetting("Сила тряски", 2.2f, 0.5f, 6.0f, 0.1f, () -> mode.is("Продвинутый") && tremorOnTurn.get());

    public final BooleanSetting prefer = new BooleanSetting("Смена стороны при ударе", true, () -> mode.is("Продвинутый"));
    private final BooleanSetting firework = new BooleanSetting("Авто-фейерверк", true, () -> mode.is("Продвинутый"));
    private final SliderSetting fireworkDelay = new SliderSetting("Задержка фейерверка", 750f, 250f, 2000f, 25f, () -> mode.is("Продвинутый") && firework.get());

    public boolean trueFireWork = false;

    private final TimerUtil fireworkTimer = new TimerUtil();
    private final Random random = new Random();

    private LivingEntity trackedTarget = null;
    private float prevTargetYaw = 0f;
    private boolean hasPrevYaw = false;
    private float turnVelocity = 0f;

    private long snapUntilMs = 0L;
    private int sideSign = 1;

    public ElytraTarget() {
        addSettings(
                mode,
                predict,
                overshoot,
                behindDistance,
                snapHoldMs,
                tremorOnTurn,
                tremorAmount,
                prefer,
                firework,
                fireworkDelay
        );
    }

    @Override
    public void onEnable() {
        trackedTarget = null;
        hasPrevYaw = false;
        turnVelocity = 0f;
        snapUntilMs = 0L;
        trueFireWork = false;
        fireworkTimer.reset();
        super.onEnable();
    }

    @Override
    public void onDisable() {
        trackedTarget = null;
        hasPrevYaw = false;
        turnVelocity = 0f;
        snapUntilMs = 0L;
        trueFireWork = false;
        super.onDisable();
    }

    @Override
    public void onEvent(Event event) {
        if (mc.player == null || mc.world == null) return;

        if (event instanceof EventUpdate) {
            LivingEntity current = Manager.FUNCTION_MANAGER.attackAura != null
                    ? Manager.FUNCTION_MANAGER.attackAura.target
                    : null;

            updateTargetTurnTracking(current);

            if (mode.is("Продвинутый") && mc.player.isGliding() && firework.get() && trueFireWork) {
                if (fireworkTimer.hasTimeElapsed(fireworkDelay.get().longValue())) {
                    InventoryUtil.inventorySwapClick2(Items.FIREWORK_ROCKET, true, false);
                    trueFireWork = false;
                    fireworkTimer.reset();
                }
            }
        }
    }

    public void nextPhase(LivingEntity target) {
        if (!prefer.get()) return;
        sideSign = -sideSign;
    }

    public void overtakingElytra(LivingEntity target, boolean attack) {
        if (mc.player == null || target == null) return;

        updateTargetTurnTracking(target);

        Vec3d predictedPos = getPredictedPos(target);
        Vec3d targetLook = target.getRotationVector();
        Vec3d flatLook = new Vec3d(targetLook.x, 0, targetLook.z);
        if (flatLook.lengthSquared() < 1.0E-5) {
            flatLook = new Vec3d(-Math.sin(Math.toRadians(target.getYaw())), 0, Math.cos(Math.toRadians(target.getYaw())));
        } else {
            flatLook = flatLook.normalize();
        }

        // Hedefin baktigi yone gore oyuncunun onunde mi arkasinda mi oldugu
        Vec3d toPlayer = mc.player.getPos().subtract(target.getPos());
        Vec3d flatToPlayer = new Vec3d(toPlayer.x, 0, toPlayer.z);
        double dotFront = flatToPlayer.lengthSquared() > 1.0E-5
                ? flatLook.dotProduct(flatToPlayer.normalize())
                : 0.0;

        // Rakibin onune gectiysen (dotFront > 0.25), hedefin arkasina konumlan ve snap tetikle
        boolean inFrontOfTarget = dotFront > 0.25;
        long now = System.currentTimeMillis();

        if (inFrontOfTarget) {
            snapUntilMs = now + snapHoldMs.get().longValue();
        }

        boolean shouldSnapBehind = now < snapUntilMs;
        Vec3d aimPos;

        if (shouldSnapBehind) {
            // Hedefin arkasina + hafif yan kayma + overshoot
            Vec3d behindOffset = flatLook.multiply(-behindDistance.get().doubleValue());
            Vec3d sideOffset = new Vec3d(-flatLook.z, 0, flatLook.x).multiply(0.85 * sideSign);
            Vec3d overOffset = getMotionVector(target).multiply(overshoot.get().doubleValue() * 0.45);
            aimPos = predictedPos.add(behindOffset).add(sideOffset).add(overOffset)
                    .add(0, target.getHeight() * 0.55, 0);
        } else {
            // Rakibin arkasinda/yanindayken normal takip + overshoot
            Vec3d overOffset = getMotionVector(target).multiply(overshoot.get().doubleValue());
            aimPos = predictedPos.add(overOffset).add(0, target.getHeight() * 0.5, 0);
        }

        applyRotation(aimPos, shouldSnapBehind);
    }

    public void targetDefault(LivingEntity target, boolean attack) {
        if (mc.player == null || target == null) return;

        updateTargetTurnTracking(target);

        Vec3d predictedPos = getPredictedPos(target).add(0, target.getHeight() * 0.5, 0);
        applyRotation(predictedPos, false);
    }

    private void updateTargetTurnTracking(LivingEntity target) {
        if (target == null || target != trackedTarget) {
            trackedTarget = target;
            hasPrevYaw = false;
            turnVelocity = 0f;
            return;
        }

        float currentYaw = target.getYaw();
        if (!hasPrevYaw) {
            prevTargetYaw = currentYaw;
            hasPrevYaw = true;
            turnVelocity = 0f;
            return;
        }

        float deltaYaw = MathHelper.wrapDegrees(currentYaw - prevTargetYaw);
        prevTargetYaw = currentYaw;
        turnVelocity = MathHelper.lerp(0.45f, turnVelocity, Math.abs(deltaYaw));
    }

    private Vec3d getMotionVector(LivingEntity entity) {
        Vec3d motion = new Vec3d(entity.getX() - entity.prevX, entity.getY() - entity.prevY, entity.getZ() - entity.prevZ);
        if (motion.lengthSquared() < 1.0E-4) {
            return entity.getRotationVector().multiply(0.25);
        }
        return motion;
    }

    private Vec3d getPredictedPos(LivingEntity entity) {
        double factor = MathHelper.clamp(predict.get().doubleValue(), 0.1, 5.0);
        return entity.getPos().add(getMotionVector(entity).multiply(factor));
    }

    private void applyRotation(Vec3d aimPos, boolean snapMode) {
        Vec3d eyePos = mc.player.getEyePos();
        double dx = aimPos.x - eyePos.x;
        double dy = aimPos.y - eyePos.y;
        double dz = aimPos.z - eyePos.z;
        double hDist = Math.sqrt(dx * dx + dz * dz);

        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0F;
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, hDist));

        // Rakip saga/sola hizli donuyorsa karakterde kontrollu titreme ekle
        if (mode.is("Продвинутый") && tremorOnTurn.get() && turnVelocity > 3.5f) {
            float intensity = MathHelper.clamp(turnVelocity / 18.0f, 0.25f, 1.0f);
            float maxJitter = tremorAmount.get().floatValue() * intensity;
            yaw += (random.nextFloat() * 2f - 1f) * maxJitter;
            pitch += (random.nextFloat() * 2f - 1f) * (maxJitter * 0.45f);
        }

        pitch = MathHelper.clamp(pitch, -89.9f, 89.9f);

        if (snapMode) {
            Manager.ROTATION.setSmooth(yaw, pitch, 1.95f, 260f, 95f, true);
        } else {
            Manager.ROTATION.setSmooth(yaw, pitch, 1.15f, 145f, 42f, true);
        }
    }
}
