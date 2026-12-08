package ru.levin.modules.movement;

import net.minecraft.entity.LivingEntity;
import net.minecraft.item.Items;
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

@SuppressWarnings("All")
@FunctionAnnotation(name = "ElytraTarget", desc = "Onune gecince de vuran predict ve surekli fisek destekli Elytra hedef modu", type = Type.Move)
public class ElytraTarget extends Function {

    public final ModeSetting mode = new ModeSetting("Mod Tipi", "Gelismis", "Normal", "Gelismis");

    private final SliderSetting predict = new SliderSetting("Predict", 2.4f, 0.2f, 5.0f, 0.1f);
    private final SliderSetting overshoot = new SliderSetting("Overshoot", 0.55f, 0.0f, 2.5f, 0.05f, () -> mode.is("Gelismis"));
    private final SliderSetting frontLead = new SliderSetting("On Payi", 1.1f, 0.0f, 3.0f, 0.1f, () -> mode.is("Gelismis"));

    public final BooleanSetting prefer = new BooleanSetting("Vurusta Taraf Degistir", true, () -> mode.is("Gelismis"));
    private final BooleanSetting firework = new BooleanSetting("Surekli Fisek", true);
    private final SliderSetting fireworkDelay = new SliderSetting("Fisek Bekleme (ms)", 850f, 300f, 2000f, 25f, () -> firework.get());

    public boolean trueFireWork = false;

    private final TimerUtil fireworkTimer = new TimerUtil();
    private LivingEntity trackedTarget = null;
    private int sideSign = 1;

    public ElytraTarget() {
        addSettings(
                mode,
                predict,
                overshoot,
                frontLead,
                prefer,
                firework,
                fireworkDelay
        );
    }

    @Override
    public void onEnable() {
        trackedTarget = null;
        trueFireWork = false;
        fireworkTimer.reset();
        super.onEnable();
    }

    @Override
    public void onDisable() {
        trackedTarget = null;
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

            if (current != trackedTarget) {
                trackedTarget = current;
            }

            // Aura kapali olsa bile elytra ile suzulurken surekli fisek basar
            if (mc.player.isGliding() && firework.get()) {
                if (fireworkTimer.hasTimeElapsed(fireworkDelay.get().longValue())) {
                    InventoryUtil.inventorySwapClick2(Items.FIREWORK_ROCKET, true, false);
                    fireworkTimer.reset();
                }
            }
        }
    }

    public void nextPhase(LivingEntity target) {
        if (!prefer.get()) return;
        sideSign = -sideSign;
    }

    // Hedefin onune gecildiginde de vurmaya izin verir
    public boolean canHitInFront(LivingEntity target) {
        if (mc.player == null || target == null) return false;
        return true;
    }

    public void overtakingElytra(LivingEntity target, boolean attack) {
        if (mc.player == null || target == null) return;

        Vec3d predictedPos = getPredictedPos(target);
        Vec3d motionVec = getMotionVector(target);

        Vec3d targetLook = target.getRotationVector();
        Vec3d flatLook = new Vec3d(targetLook.x, 0, targetLook.z);
        if (flatLook.lengthSquared() < 1.0E-5) {
            flatLook = new Vec3d(-Math.sin(Math.toRadians(target.getYaw())), 0, Math.cos(Math.toRadians(target.getYaw())));
        } else {
            flatLook = flatLook.normalize();
        }

        Vec3d toPlayer = mc.player.getPos().subtract(target.getPos());
        Vec3d flatToPlayer = new Vec3d(toPlayer.x, 0, toPlayer.z);
        double dotFront = flatToPlayer.lengthSquared() > 1.0E-5
                ? flatLook.dotProduct(flatToPlayer.normalize())
                : 0.0;

        boolean inFrontOfTarget = dotFront > 0.2;
        Vec3d aimPos;

        if (inFrontOfTarget) {
            // Rakibin onundeyken de predict + yan/on payi ile vurabilir pozisyonda kal
            Vec3d sideOffset = new Vec3d(-flatLook.z, 0, flatLook.x).multiply(0.65 * sideSign);
            Vec3d frontOffset = motionVec.multiply(frontLead.get().doubleValue());
            Vec3d overOffset = motionVec.multiply(overshoot.get().doubleValue() * 0.5);
            aimPos = predictedPos.add(sideOffset).add(frontOffset).add(overOffset)
                    .add(0, target.getHeight() * 0.52, 0);
        } else {
            // Normal predict + overshoot takip
            Vec3d overOffset = motionVec.multiply(overshoot.get().doubleValue());
            aimPos = predictedPos.add(overOffset).add(0, target.getHeight() * 0.5, 0);
        }

        applyRotation(aimPos);
    }

    public void targetDefault(LivingEntity target, boolean attack) {
        if (mc.player == null || target == null) return;

        Vec3d predictedPos = getPredictedPos(target).add(0, target.getHeight() * 0.5, 0);
        applyRotation(predictedPos);
    }

    private Vec3d getMotionVector(LivingEntity entity) {
        Vec3d motion = new Vec3d(entity.getX() - entity.prevX, entity.getY() - entity.prevY, entity.getZ() - entity.prevZ);
        if (motion.lengthSquared() < 1.0E-4) {
            return entity.getRotationVector().multiply(0.25);
        }
        return motion;
    }

    private Vec3d getPredictedPos(LivingEntity entity) {
        double factor = Math.max(0.1, Math.min(5.0, predict.get().doubleValue()));
        return entity.getPos().add(getMotionVector(entity).multiply(factor));
    }

    private void applyRotation(Vec3d aimPos) {
        Vec3d eyePos = mc.player.getEyePos();
        double dx = aimPos.x - eyePos.x;
        double dy = aimPos.y - eyePos.y;
        double dz = aimPos.z - eyePos.z;
        double hDist = Math.sqrt(dx * dx + dz * dz);

        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0F;
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, hDist));
        pitch = Math.max(-89.9f, Math.min(89.9f, pitch));

        // Titreme kaldirildi; Polar/MLSAC icin daha temiz ve akici donus
        Manager.ROTATION.setSmooth(yaw, pitch, 1.25f, 150f, 45f, true);
    }
}
