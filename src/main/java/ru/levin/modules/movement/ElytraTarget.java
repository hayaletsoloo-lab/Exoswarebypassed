package ru.levin.modules.movement;

import net.minecraft.entity.LivingEntity;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import ru.levin.events.Event;
import ru.levin.events.impl.EventUpdate;
import ru.levin.manager.Manager;
import ru.levin.modules.combat.rotation.AimDrift;
import ru.levin.modules.Function;
import ru.levin.modules.FunctionAnnotation;
import ru.levin.modules.Type;
import ru.levin.modules.setting.BooleanSetting;
import ru.levin.modules.setting.ModeSetting;
import ru.levin.modules.setting.SliderSetting;
import ru.levin.util.player.InventoryUtil;
import ru.levin.util.player.TimerUtil;

import java.util.concurrent.ThreadLocalRandom;

@SuppressWarnings("All")
@FunctionAnnotation(name = "ElytraTarget", desc = "Chases and intercepts targets on elytra, with ghost hit guard and silent firework", type = Type.Move)
public class ElytraTarget extends Function {

    public final ModeSetting mode = new ModeSetting("Mode", "Advanced", "Normal", "Advanced");

    // --- Aim / prediction ---
    private final SliderSetting predictTicks  = new SliderSetting("Max Predict Ticks", 3.0f, 0.5f, 8.0f, 0.5f);
    private final BooleanSetting intercept    = new BooleanSetting("Intercept Fleeing", true);
    private final SliderSetting overshoot     = new SliderSetting("Overshoot", 0.4f, 0.0f, 2.0f, 0.05f, () -> mode.is("Advanced"));
    private final SliderSetting sideOffset    = new SliderSetting("Side Offset", 0.65f, 0.0f, 2.0f, 0.05f, () -> mode.is("Advanced"));
    public final BooleanSetting prefer        = new BooleanSetting("Swap Side On Hit", true, () -> mode.is("Advanced"));

    // --- Rotation ---
    private final BooleanSetting bodyDrift    = new BooleanSetting("Body Drift", true);
    private final SliderSetting minYawSpeed   = new SliderSetting("Min Yaw Speed", 15f, 5f, 40f, 1f);
    private final SliderSetting maxYawSpeed   = new SliderSetting("Max Yaw Speed", 40f, 15f, 90f, 1f);
    private final SliderSetting maxPitchSpeed = new SliderSetting("Max Pitch Speed", 12f, 2f, 40f, 1f);

    // --- Ghost hit guard ---
    private final BooleanSetting ghostGuard   = new BooleanSetting("Ghost Hit Guard", true);
    private final SliderSetting hitReach      = new SliderSetting("Hit Reach", 3.0f, 2.0f, 6.0f, 0.1f, () -> ghostGuard.get());
    private final SliderSetting hitMargin     = new SliderSetting("Hit Margin", 0.35f, 0.0f, 1.0f, 0.05f, () -> ghostGuard.get());

    // --- Firework ---
    private final BooleanSetting firework       = new BooleanSetting("Auto Firework", true);
    private final BooleanSetting silentFirework = new BooleanSetting("Silent Firework", true, () -> firework.get());
    private final BooleanSetting smartBoost     = new BooleanSetting("Smart Boost", true, () -> firework.get());
    private final SliderSetting fireworkDelay   = new SliderSetting("Firework Delay (ms)", 900f, 300f, 2500f, 50f, () -> firework.get());
    private final SliderSetting fireworkJitter  = new SliderSetting("Firework Jitter (ms)", 120f, 0f, 400f, 10f, () -> firework.get());

    /** Set to true by AttackAura right after a hit: fire a rocket while attack cooldown is low anyway. */
    public boolean trueFireWork = false;

    private final TimerUtil fireworkTimer = new TimerUtil();
    private long jitterMs = 0L;
    private long trueSince = 0L;
    private LivingEntity trackedTarget = null;
    private int sideSign = 1;
    private final AimDrift aimDrift = new AimDrift();

    public ElytraTarget() {
        addSettings(
                mode, predictTicks, intercept, overshoot, sideOffset, prefer,
                bodyDrift, minYawSpeed, maxYawSpeed, maxPitchSpeed,
                ghostGuard, hitReach, hitMargin,
                firework, silentFirework, smartBoost, fireworkDelay, fireworkJitter
        );
    }

    @Override
    public void onEnable() {
        trackedTarget = null;
        trueFireWork = false;
        trueSince = 0L;
        jitterMs = rollJitter();
        fireworkTimer.reset();
        super.onEnable();
    }

    @Override
    public void onDisable() {
        aimDrift.setTarget(null);
        trackedTarget = null;
        trueFireWork = false;
        super.onDisable();
    }

    @Override
    public void onEvent(Event event) {
        if (mc.player == null || mc.world == null) return;
        if (!(event instanceof EventUpdate)) return;

        trackedTarget = Manager.FUNCTION_MANAGER.attackAura != null
                ? Manager.FUNCTION_MANAGER.attackAura.target
                : null;

        if (firework.get() && mc.player.isGliding() && mc.currentScreen == null) {
            handleFirework(trackedTarget);
        }
    }

    // ------------------------------------------------------------------ firework

    private void handleFirework(LivingEntity target) {
        long now = System.currentTimeMillis();

        if (trueFireWork) {
            if (trueSince == 0L) trueSince = now;
            if (now - trueSince > 500L) { trueFireWork = false; trueSince = 0L; }
        }

        if (!fireworkTimer.hasTimeElapsed(350L)) return; // hard minimum gap

        double cooldown = mc.player.getAttackCooldownProgress(0.5f);
        double dist = target != null ? mc.player.getPos().distanceTo(target.getPos()) : 99.0;

        // Swapping the held item resets attack cooldown, so never swap while a hit is about to be ready.
        boolean cooldownSafe = target == null || cooldown < 0.45 || dist > hitReach.get().doubleValue() + 2.0;
        if (!cooldownSafe) return;

        boolean losing = false;
        if (smartBoost.get() && target != null && dist > 6.0) {
            double mySpeed = mc.player.getVelocity().length();
            double targetSpeed = motion(target).length();
            losing = mySpeed < targetSpeed + 0.05;
        }

        boolean timerReady = fireworkTimer.hasTimeElapsed(fireworkDelay.get().longValue() + jitterMs);

        if (trueFireWork || losing || timerReady) {
            useFirework();
            fireworkTimer.reset();
            jitterMs = rollJitter();
            trueFireWork = false;
            trueSince = 0L;
        }
    }

    private void useFirework() {
        int slot = -1;
        for (int i = 0; i < 9; i++) {
            if (mc.player.getInventory().getStack(i).isOf(Items.FIREWORK_ROCKET)) { slot = i; break; }
        }

        if (!silentFirework.get() || slot == -1) {
            InventoryUtil.inventorySwapClick2(Items.FIREWORK_ROCKET, true, false);
            return;
        }

        // Hotbar select -> use -> select back. The server sees the rocket actually held when it is used,
        // and the slot-back packet follows on the next interaction tick like a normal player.
        int original = mc.player.getInventory().selectedSlot;
        mc.player.getInventory().selectedSlot = slot;
        mc.interactionManager.interactItem(mc.player, Hand.MAIN_HAND);
        mc.player.swingHand(Hand.MAIN_HAND);
        mc.player.getInventory().selectedSlot = original;
    }

    private long rollJitter() {
        int j = fireworkJitter.get().intValue();
        if (j <= 0) return 0L;
        return ThreadLocalRandom.current().nextInt(-j, j + 1);
    }

    // ------------------------------------------------------------------ ghost hit guard

    public void nextPhase(LivingEntity target) {
        if (!prefer.get()) return;
        sideSign = -sideSign;
    }

    /**
     * True when a hit now will still be inside reach once the server processes it.
     * Looks one tick ahead for both players and refuses hits while we are in front of the target
     * and drifting away from it (the typical overtake ghost hit).
     */
    public boolean isHitSafe(LivingEntity target) {
        if (!ghostGuard.get()) return true;
        if (mc.player == null || target == null) return false;

        double limit = hitReach.get().doubleValue() - hitMargin.get().doubleValue();

        Vec3d eye = mc.player.getEyePos();
        Vec3d eyeNext = eye.add(mc.player.getVelocity());
        Box box = target.getBoundingBox();
        Box boxNext = box.offset(motion(target));

        double nowDist = boxDistance(eye, box);
        double nextDist = boxDistance(eyeNext, boxNext);

        if (nowDist > limit || nextDist > limit) return false;

        boolean ahead = isAhead(target) > 0.35;
        if (ahead && nextDist > nowDist) return false;

        return true;
    }

    private double isAhead(LivingEntity target) {
        Vec3d dir = flatDirection(target);
        Vec3d toPlayer = mc.player.getPos().subtract(target.getPos());
        Vec3d flat = new Vec3d(toPlayer.x, 0, toPlayer.z);
        if (flat.lengthSquared() < 1.0E-5) return 0.0;
        return dir.dotProduct(flat.normalize());
    }

    private double boxDistance(Vec3d p, Box b) {
        double dx = Math.max(Math.max(b.minX - p.x, 0.0), p.x - b.maxX);
        double dy = Math.max(Math.max(b.minY - p.y, 0.0), p.y - b.maxY);
        double dz = Math.max(Math.max(b.minZ - p.z, 0.0), p.z - b.maxZ);
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    // ------------------------------------------------------------------ aiming

    public void overtakingElytra(LivingEntity target, boolean attack) {
        if (mc.player == null || target == null) return;

        Vec3d tv = motion(target);
        Vec3d predicted = interceptPoint(target);
        Vec3d dir = flatDirection(target);

        Vec3d aim;
        if (isAhead(target) > 0.2) {
            // We are in front of the target: aim for a trailing side point instead of crossing its path.
            Vec3d side = new Vec3d(-dir.z, 0, dir.x).multiply(sideOffset.get().doubleValue() * sideSign);
            Vec3d back = dir.multiply(-0.6);
            aim = predicted.add(side).add(back);
        } else {
            aim = predicted.add(tv.multiply(overshoot.get().doubleValue()));
        }

        applyRotation(aim.add(bodyOffset(target, attack)));
    }

    public void targetDefault(LivingEntity target, boolean attack) {
        if (mc.player == null || target == null) return;
        applyRotation(interceptPoint(target).add(bodyOffset(target, attack)));
    }

    /** Offset from the target's feet to the point we aim at. Drifts randomly inside the hitbox; call once per tick. */
    private Vec3d bodyOffset(LivingEntity target, boolean attacking) {
        if (!bodyDrift.get()) return new Vec3d(0, target.getHeight() * 0.5, 0);
        aimDrift.setTarget(target);
        return aimDrift.getDriftPosition(target, attacking).subtract(target.getPos());
    }

    private Vec3d interceptPoint(LivingEntity target) {
        Vec3d tv = motion(target);
        double t = predictTicks.get().doubleValue();
        if (intercept.get()) {
            double dist = mc.player.getPos().distanceTo(target.getPos());
            double mySpeed = Math.max(mc.player.getVelocity().length(), 0.35);
            t = MathHelper.clamp(dist / mySpeed, 0.0, t);
        }
        return target.getPos().add(tv.multiply(t));
    }

    private Vec3d motion(LivingEntity e) {
        Vec3d m = new Vec3d(e.getX() - e.prevX, e.getY() - e.prevY, e.getZ() - e.prevZ);
        return m.lengthSquared() < 1.0E-4 ? Vec3d.ZERO : m;
    }

    private Vec3d flatDirection(LivingEntity e) {
        Vec3d m = motion(e);
        Vec3d flat = new Vec3d(m.x, 0, m.z);
        if (flat.lengthSquared() > 1.0E-4) return flat.normalize();
        double yaw = Math.toRadians(e.getYaw());
        return new Vec3d(-Math.sin(yaw), 0, Math.cos(yaw));
    }

    private void applyRotation(Vec3d aimPos) {
        Vec3d eye = mc.player.getEyePos();
        double dx = aimPos.x - eye.x;
        double dy = aimPos.y - eye.y;
        double dz = aimPos.z - eye.z;
        double hDist = Math.sqrt(dx * dx + dz * dz);

        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0F;
        float pitch = MathHelper.clamp((float) -Math.toDegrees(Math.atan2(dy, hDist)), -89.9f, 89.9f);

        float dYaw = Math.abs(MathHelper.wrapDegrees(yaw - Manager.ROTATION.getYaw()));
        float dPitch = Math.abs(pitch - Manager.ROTATION.getPitch());

        // Speed scales with the angular error: fast when far off, gentle when close. Random per tick.
        float wobble = 0.92f + ThreadLocalRandom.current().nextFloat() * 0.16f;
        float yawSpeed = MathHelper.clamp(dYaw * 0.35f, minYawSpeed.get().floatValue(), maxYawSpeed.get().floatValue()) * wobble;
        float pitchSpeed = MathHelper.clamp(dPitch * 0.3f, 1.5f, maxPitchSpeed.get().floatValue()) * wobble;

        Manager.ROTATION.setSmooth(yaw, pitch, 1.6f, yawSpeed, pitchSpeed, true);
    }
}
