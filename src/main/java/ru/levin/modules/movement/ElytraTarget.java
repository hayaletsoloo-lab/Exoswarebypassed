package ru.levin.modules.movement;

import net.minecraft.entity.LivingEntity;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import ru.levin.events.Event;
import ru.levin.events.impl.EventUpdate;
import ru.levin.manager.Manager;
import ru.levin.modules.Function;
import ru.levin.modules.FunctionAnnotation;
import ru.levin.modules.Type;
import ru.levin.modules.combat.rotation.AimDrift;
import ru.levin.modules.setting.BooleanSetting;
import ru.levin.modules.setting.ModeSetting;
import ru.levin.modules.setting.SliderSetting;

import java.util.concurrent.ThreadLocalRandom;

@SuppressWarnings("All")
@FunctionAnnotation(name = "ElytraTarget", desc = "Polar-tuned ElytraTarget module", type = Type.Move)
public class ElytraTarget extends Function {

    public final ModeSetting mode = new ModeSetting("Mode", "Legit", "Legit", "TuxKopter", "Normal");

    // --- Rotasyon & Hitbox Ayarları ---
    private final BooleanSetting useAimDrift  = new BooleanSetting("Use AimDrift", true);
    private final SliderSetting hitboxPad     = new SliderSetting("Hitbox Pad", 0.05f, 0.01f, 0.20f, 0.01f);
    private final SliderSetting maxYawStep    = new SliderSetting("Max Yaw Step", 36f, 8f, 75f, 1f);
    private final SliderSetting maxPitchStep  = new SliderSetting("Max Pitch Step", 18f, 3f, 35f, 1f);
    private final SliderSetting accelLimit    = new SliderSetting("Accel Limit", 7.5f, 2f, 20f, 0.5f);

    // --- Predict Ayarları ---
    private final BooleanSetting predict      = new BooleanSetting("Predict", true);
    private final SliderSetting predictTicks  = new SliderSetting("Predict Ticks", 3.0f, 0.5f, 8.0f, 0.25f, predict::get);
    private final SliderSetting predictLong   = new SliderSetting("Predict Long", 1.25f, 0.2f, 3.0f, 0.05f, predict::get);

    // --- Sessiz Fişek Ayarları (1 = 100ms, 20 = 2000ms) ---
    private final BooleanSetting autoFirework  = new BooleanSetting("Auto Firework", true);
    private final SliderSetting catchUpDist    = new SliderSetting("Catch-Up Dist", 6.0f, 3.5f, 15.0f, 0.5f);
    private final SliderSetting fireworkDelay  = new SliderSetting("Firework Delay", 10f, 1f, 20f, 1f);
    private final SliderSetting fireworkJitter = new SliderSetting("Firework Jitter (ms)", 140f, 0f, 400f, 10f);
    private final SliderSetting returnDelayMs  = new SliderSetting("Return Delay (ms)", 90f, 55f, 180f, 5f);

    private final AimDrift aimDrift = new AimDrift();

    private float lastYawStep = 0f;
    private float lastPitchStep = 0f;

    private enum RocketStep {
        IDLE,
        SWITCHED_TO_ROCKET,
        USED_WAIT_RETURN
    }

    private RocketStep rocketStep = RocketStep.IDLE;
    private int prevSlot = -1;
    private int rocketSlot = -1;
    private long stepTimestamp = 0L;
    private long lastRocketMs = 0L;
    private long currentCycleDelayMs = 1000L;

    public ElytraTarget() {
        addSettings(
                mode,
                useAimDrift,
                hitboxPad,
                maxYawStep,
                maxPitchStep,
                accelLimit,
                predict,
                predictTicks,
                predictLong,
                autoFirework,
                catchUpDist,
                fireworkDelay,
                fireworkJitter,
                returnDelayMs
        );
        this.currentCycleDelayMs = computeNextDelayMs();
    }

    @Override
    public void onEnable() {
        resetRotationState();
        abortRocketSequence();
        this.currentCycleDelayMs = computeNextDelayMs();
        super.onEnable();
    }

    @Override
    public void onDisable() {
        resetRotationState();
        abortRocketSequence();
        super.onDisable();
    }

    @Override
    public void onEvent(Event event) {
        if (mc.player == null || mc.world == null) return;
        if (!(event instanceof EventUpdate)) return;

        LivingEntity target = resolveTarget();

        if (!mc.player.isGliding()) {
            resetRotationState();
            abortRocketSequence();
            return;
        }

        // Fişek durum makinesi (hedef geçici kaybolsa bile slot geri dönüşünü tamamlamak için çalışır)
        tickCooldownSafeFirework(target);

        if (target == null) {
            lastYawStep *= 0.5f;
            lastPitchStep *= 0.5f;
            aimDrift.setTarget(null);
            return;
        }

        Vec3d aimPoint = resolveAimPoint(target, true);
        stepPolarRotation(aimPoint);
    }

    // --- Dış Modüller (AttackAura vb.) İçin Yardımcı Metotlar ---

    public boolean isRocketBusy() {
        return rocketStep != RocketStep.IDLE;
    }

    public void notifyAttackPerformed() {
        long baseMs = fireworkDelay.get().longValue() * 100L;
        long shiftBack = Math.max(250L, baseMs - 350L);
        this.lastRocketMs = Math.max(this.lastRocketMs, System.currentTimeMillis() - shiftBack);
    }

    // Ayarlarda görünmeyen dahili Polar predict hit kontrolü
    public boolean allowPredictHit(LivingEntity target, double reach) {
        if (mc.player == null || target == null || !target.isAlive() || target.isDead()) {
            return false;
        }

        double clampedReach = Math.min(Math.max(reach, 3.0), 3.05);
        Box realBox = target.getBoundingBox();

        if (!predict.get()) {
            return distanceToBox(mc.player.getEyePos(), realBox) <= clampedReach;
        }

        return canHitDuringPredict(target, clampedReach);
    }

    // --- Hedef ve Aim Hesaplama ---

    private LivingEntity resolveTarget() {
        if (Manager.FUNCTION_MANAGER == null || Manager.FUNCTION_MANAGER.attackAura == null) {
            return null;
        }
        LivingEntity target = Manager.FUNCTION_MANAGER.attackAura.target;
        if (target == null || !target.isAlive() || target.isDead()) {
            return null;
        }
        return target;
    }

    private Vec3d resolveAimPoint(LivingEntity target, boolean attacking) {
        Box box = target.getBoundingBox();
        Vec3d center = box.getCenter();
        double pad = hitboxPad.get().doubleValue();

        Vec3d rawPoint = center;
        if (useAimDrift.get()) {
            aimDrift.setTarget(target);
            Vec3d drifted = aimDrift.getDriftPosition(target, attacking);
            if (drifted != null) {
                rawPoint = drifted;
            }
        }

        Vec3d clampedDrift = clampToHitbox(rawPoint, box, center, pad);
        Vec3d predicted = computePolarPredictedPoint(target, clampedDrift);
        return clampToHitbox(predicted, box, center, pad);
    }

    private Vec3d computePolarPredictedPoint(LivingEntity target, Vec3d basePoint) {
        if (!predict.get() || mc.player == null || target == null) {
            return basePoint;
        }

        double rawVx = target.getX() - target.prevX;
        double rawVy = target.getY() - target.prevY;
        double rawVz = target.getZ() - target.prevZ;

        Vec3d instVel = new Vec3d(
                MathHelper.clamp(rawVx, -2.5, 2.5),
                MathHelper.clamp(rawVy, -2.0, 2.0),
                MathHelper.clamp(rawVz, -2.5, 2.5)
        );

        Vec3d playerVel = mc.player.getVelocity();
        double dist = mc.player.getEyePos().distanceTo(target.getBoundingBox().getCenter());
        double nearScale = MathHelper.clamp((dist - 2.2) / 5.5, 0.20, 1.0);

        float ticks = predictTicks.get().floatValue();
        float longFactor = predictLong.get().floatValue();

        double shortWeight = 0.65;
        double longWeight = 0.35 * longFactor;

        Vec3d shortLead = instVel.multiply(ticks * shortWeight);
        Vec3d longLead = new Vec3d(
                instVel.x * longWeight,
                instVel.y * longWeight * 0.65,
                instVel.z * longWeight
        ).multiply(ticks * 0.5);

        Vec3d relComp = new Vec3d(
                (instVel.x - playerVel.x * 0.15) * 0.15,
                instVel.y * 0.10,
                (instVel.z - playerVel.z * 0.15) * 0.15
        );

        Vec3d offset = shortLead.add(longLead).add(relComp).multiply(nearScale);
        return basePoint.add(offset);
    }

    private Vec3d clampToHitbox(Vec3d point, Box box, Vec3d fallbackCenter, double pad) {
        double minX = box.minX + pad;
        double maxX = box.maxX - pad;
        double minY = box.minY + pad;
        double maxY = box.maxY - pad;
        double minZ = box.minZ + pad;
        double maxZ = box.maxZ - pad;

        double x = (minX <= maxX) ? MathHelper.clamp(point.x, minX, maxX) : fallbackCenter.x;
        double y = (minY <= maxY) ? MathHelper.clamp(point.y, minY, maxY) : fallbackCenter.y;
        double z = (minZ <= maxZ) ? MathHelper.clamp(point.z, minZ, maxZ) : fallbackCenter.z;

        return new Vec3d(x, y, z);
    }

    private void stepPolarRotation(Vec3d aimPos) {
        if (mc.player == null || Manager.ROTATION == null) return;

        Vec3d eye = mc.player.getEyePos();
        double dx = aimPos.x - eye.x;
        double dy = aimPos.y - eye.y;
        double dz = aimPos.z - eye.z;
        double hDist = Math.max(1.0E-4, Math.sqrt(dx * dx + dz * dz));

        float desiredYaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
        float desiredPitch = MathHelper.clamp((float) -Math.toDegrees(Math.atan2(dy, hDist)), -89.9f, 89.9f);

        float currYaw = Manager.ROTATION.getYaw();
        float currPitch = Manager.ROTATION.getPitch();

        float diffYaw = MathHelper.wrapDegrees(desiredYaw - currYaw);
        float diffPitch = desiredPitch - currPitch;

        float yawFactor = MathHelper.clamp(0.28f + (Math.abs(diffYaw) / 120.0f) * 0.22f, 0.25f, 0.52f);
        float pitchFactor = MathHelper.clamp(0.22f + (Math.abs(diffPitch) / 60.0f) * 0.18f, 0.20f, 0.42f);

        float targetYawStep = MathHelper.clamp(diffYaw * yawFactor, -maxYawStep.get().floatValue(), maxYawStep.get().floatValue());
        float targetPitchStep = MathHelper.clamp(diffPitch * pitchFactor, -maxPitchStep.get().floatValue(), maxPitchStep.get().floatValue());

        float maxAccel = accelLimit.get().floatValue();
        float nextYawStep = MathHelper.clamp(targetYawStep, lastYawStep - maxAccel, lastYawStep + maxAccel);
        float nextPitchStep = MathHelper.clamp(targetPitchStep, lastPitchStep - (maxAccel * 0.65f), lastPitchStep + (maxAccel * 0.65f));

        if (Math.abs(nextYawStep) > Math.abs(diffYaw)) nextYawStep = diffYaw;
        if (Math.abs(nextPitchStep) > Math.abs(diffPitch)) nextPitchStep = diffPitch;

        float nextYaw = currYaw + nextYawStep;
        float nextPitch = MathHelper.clamp(currPitch + nextPitchStep, -89.9f, 89.9f);

        float gcd = getGcd();
        if (gcd > 0.0f) {
            int yawSteps = Math.round((nextYaw - currYaw) / gcd);
            int pitchSteps = Math.round((nextPitch - currPitch) / gcd);
            nextYaw = currYaw + (yawSteps * gcd);
            nextPitch = MathHelper.clamp(currPitch + (pitchSteps * gcd), -89.9f, 89.9f);
        }

        lastYawStep = nextYaw - currYaw;
        lastPitchStep = nextPitch - currPitch;

        float yawSpeed = Math.max(1.0f, Math.abs(lastYawStep));
        float pitchSpeed = Math.max(1.0f, Math.abs(lastPitchStep));
        Manager.ROTATION.setSmooth(nextYaw, nextPitch, 1.0f, yawSpeed, pitchSpeed, true);
    }

    private void resetRotationState() {
        lastYawStep = 0f;
        lastPitchStep = 0f;
        aimDrift.setTarget(null);
    }

    private float getGcd() {
        double sens = mc.options.getMouseSensitivity().getValue();
        double f = sens * 0.6 + 0.2;
        return (float) (f * f * f * 1.2);
    }

    // --- Dahili Predict Hit Doğrulaması ---

    private boolean canHitDuringPredict(LivingEntity target, double maxReach) {
        Vec3d eyePos = mc.player.getEyePos();
        Box realBox = target.getBoundingBox().expand(0.05);

        double currentDist = distanceToBox(eyePos, realBox);
        Vec3d playerNextVel = mc.player.getVelocity();
        Vec3d targetNextVel = new Vec3d(
                target.getX() - target.prevX,
                target.getY() - target.prevY,
                target.getZ() - target.prevZ
        );
        Box nextBox = realBox.offset(
                MathHelper.clamp(targetNextVel.x, -2.5, 2.5),
                MathHelper.clamp(targetNextVel.y, -2.0, 2.0),
                MathHelper.clamp(targetNextVel.z, -2.5, 2.5)
        );
        double nextDist = distanceToBox(eyePos.add(playerNextVel), nextBox);

        if (Math.min(currentDist, nextDist) > maxReach) {
            return false;
        }

        return isRotationReasonableForRealBox(eyePos, realBox);
    }

    private boolean isRotationReasonableForRealBox(Vec3d eyePos, Box realBox) {
        if (Manager.ROTATION == null) return true;

        Vec3d center = realBox.getCenter();
        double dx = center.x - eyePos.x;
        double dy = center.y - eyePos.y;
        double dz = center.z - eyePos.z;
        double hDist = Math.max(1.0E-4, Math.sqrt(dx * dx + dz * dz));

        float neededYaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
        float neededPitch = MathHelper.clamp((float) -Math.toDegrees(Math.atan2(dy, hDist)), -89.9f, 89.9f);

        float currYaw = Manager.ROTATION.getYaw();
        float currPitch = Manager.ROTATION.getPitch();

        float yawDiff = Math.abs(MathHelper.wrapDegrees(neededYaw - currYaw));
        float pitchDiff = Math.abs(neededPitch - currPitch);

        return yawDiff <= 38.0f && pitchDiff <= 26.0f;
    }

    private double distanceToBox(Vec3d point, Box box) {
        double dx = Math.max(Math.max(box.minX - point.x, 0.0), point.x - box.maxX);
        double dy = Math.max(Math.max(box.minY - point.y, 0.0), point.y - box.maxY);
        double dz = Math.max(Math.max(box.minZ - point.z, 0.0), point.z - box.maxZ);
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    // --- Kılıç Cooldown Korumalı Silent Fişek ---

    private long computeNextDelayMs() {
        long baseDelayMs = fireworkDelay.get().longValue() * 100L;
        long jitterRange = Math.max(0L, fireworkJitter.get().longValue());

        if (jitterRange == 0L) {
            return Math.max(100L, baseDelayMs);
        }

        long delta = ThreadLocalRandom.current().nextLong(-jitterRange, jitterRange + 1L);
        long minFloor = Math.min(100L, baseDelayMs);
        return Math.max(minFloor, baseDelayMs + delta);
    }

    private boolean isWeaponCooldownSafeForRocket(LivingEntity target) {
        if (mc.player == null) return false;
        float cd = mc.player.getAttackCooldownProgress(0.5f);

        if (target != null) {
            double dist = mc.player.getEyePos().distanceTo(target.getBoundingBox().getCenter());
            if (dist <= 3.6 && cd >= 0.82f) {
                return false;
            }
        }

        return cd < 0.82f;
    }

    private void tickCooldownSafeFirework(LivingEntity target) {
        if (!autoFirework.get() || mc.player == null || mc.world == null || mc.interactionManager == null) {
            abortRocketSequence();
            return;
        }

        if (!mc.player.isGliding() || mc.currentScreen != null) {
            abortRocketSequence();
            return;
        }

        long now = System.currentTimeMillis();

        switch (rocketStep) {
            case IDLE -> {
                if (target == null) return;
                if (now - lastRocketMs < currentCycleDelayMs) return;
                if (!isWeaponCooldownSafeForRocket(target)) return;

                double dist = mc.player.getEyePos().distanceTo(target.getBoundingBox().getCenter());
                double mySpeed = mc.player.getVelocity().length();
                double targetSpeed = new Vec3d(
                        target.getX() - target.prevX,
                        target.getY() - target.prevY,
                        target.getZ() - target.prevZ
                ).length();

                boolean shouldCatchUp = dist >= catchUpDist.get().doubleValue()
                        || (dist > 4.2 && targetSpeed > mySpeed + 0.08);
                if (!shouldCatchUp) return;

                int foundSlot = findFireworkSlotInHotbar();
                if (foundSlot == -1) return;

                prevSlot = mc.player.getInventory().selectedSlot;
                rocketSlot = foundSlot;

                if (prevSlot != rocketSlot) {
                    setSelectedSlotSynced(rocketSlot);
                    stepTimestamp = now;
                    rocketStep = RocketStep.SWITCHED_TO_ROCKET;
                } else {
                    fireRocketOnce(now);
                    rocketStep = RocketStep.IDLE;
                }
            }

            case SWITCHED_TO_ROCKET -> {
                if (mc.player.getInventory().selectedSlot != rocketSlot) {
                    abortRocketSequence();
                    return;
                }
                fireRocketOnce(now);
                stepTimestamp = now;
                rocketStep = RocketStep.USED_WAIT_RETURN;
            }

            case USED_WAIT_RETURN -> {
                long returnJitter = ThreadLocalRandom.current().nextLong(0L, 25L);
                if (now - stepTimestamp >= returnDelayMs.get().longValue() + returnJitter) {
                    if (prevSlot >= 0 && prevSlot <= 8 && mc.player.getInventory().selectedSlot != prevSlot) {
                        setSelectedSlotSynced(prevSlot);
                    }
                    prevSlot = -1;
                    rocketSlot = -1;
                    rocketStep = RocketStep.IDLE;
                }
            }
        }
    }

    private void fireRocketOnce(long now) {
        if (mc.player == null || mc.interactionManager == null) return;
        mc.interactionManager.interactItem(mc.player, Hand.MAIN_HAND);
        mc.player.swingHand(Hand.MAIN_HAND);
        lastRocketMs = now;
        currentCycleDelayMs = computeNextDelayMs();
    }

    private void setSelectedSlotSynced(int slot) {
        if (mc.player == null || mc.getNetworkHandler() == null) return;
        if (slot < 0 || slot > 8) return;
        mc.player.getInventory().selectedSlot = slot;
        mc.getNetworkHandler().sendPacket(new UpdateSelectedSlotC2SPacket(slot));
    }

    private void abortRocketSequence() {
        if (prevSlot >= 0 && prevSlot <= 8 && mc.player != null && mc.player.getInventory().selectedSlot != prevSlot) {
            setSelectedSlotSynced(prevSlot);
        }
        prevSlot = -1;
        rocketSlot = -1;
        rocketStep = RocketStep.IDLE;
    }

    private int findFireworkSlotInHotbar() {
        if (mc.player == null) return -1;
        for (int i = 0; i < 9; i++) {
            if (mc.player.getInventory().getStack(i).isOf(Items.FIREWORK_ROCKET)) {
                return i;
            }
        }
        return -1;
    }
}
