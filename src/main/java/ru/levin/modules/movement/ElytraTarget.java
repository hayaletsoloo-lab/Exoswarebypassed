package ru.levin.modules.movement;

import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.passive.AnimalEntity;
import net.minecraft.entity.passive.VillagerEntity;
import net.minecraft.entity.player.PlayerEntity;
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
import ru.levin.modules.setting.SliderSetting;

import java.util.concurrent.ThreadLocalRandom;

@SuppressWarnings("All")
@FunctionAnnotation(name = "ElytraTarget", desc = "Elytra rotation, predict and silent firework", type = Type.Move)
public class ElytraTarget extends Function {

    // Sadece Predict ve Firework ayarları
    private final BooleanSetting predict       = new BooleanSetting("Predict", true);
    private final SliderSetting predictTicks   = new SliderSetting("Predict Ticks", 3.0f, 0.5f, 8.0f, 0.25f, predict::get);
    private final SliderSetting predictLong    = new SliderSetting("Predict Long", 1.25f, 0.2f, 3.0f, 0.05f, predict::get);

    private final BooleanSetting autoFirework  = new BooleanSetting("Auto Firework", true);
    private final SliderSetting catchUpDist    = new SliderSetting("Catch-Up Dist", 6.0f, 3.5f, 15.0f, 0.5f, autoFirework::get);
    private final SliderSetting fireworkDelay  = new SliderSetting("Firework Delay", 10f, 1f, 20f, 1f, autoFirework::get);
    private final SliderSetting fireworkJitter = new SliderSetting("Firework Jitter (ms)", 140f, 0f, 400f, 10f, autoFirework::get);
    private final SliderSetting returnDelayMs  = new SliderSetting("Return Delay (ms)", 95f, 60f, 180f, 5f, autoFirework::get);

    // Sabit / ayarsız AimDrift ve tam hitbox sınırları
    private final AimDrift aimDrift = new AimDrift();
    private static final double FIXED_HITBOX_PAD = 0.02;
    private static final double SCAN_RANGE = 48.0;

    private float lastYawStep = 0f;
    private float lastPitchStep = 0f;

    private enum RocketStep {
        IDLE,
        PACKET_SWITCHED,
        USED_WAIT_RESTORE
    }

    private RocketStep rocketStep = RocketStep.IDLE;
    private int activeClientSlot = -1;
    private int rocketSlot = -1;
    private long stepTimestamp = 0L;
    private long lastRocketMs = 0L;
    private long currentCycleDelayMs = 1000L;
    private boolean preserveCooldownActive = false;

    public ElytraTarget() {
        addSettings(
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

        syncWeaponCooldownProtection();

        if (!mc.player.isGliding()) {
            resetRotationState();
            abortRocketSequence();
            return;
        }

        // Fişek, AttackAura kapalıyken bile hedefe yaklaşmak/yakalamak için çalışır
        LivingEntity fireworkTarget = resolveFireworkTarget();
        tickSilentFirework(fireworkTarget);

        // Rotasyon ve aim yalnızca AttackAura aktif ve geçerli hedef varken çalışır
        LivingEntity rotationTarget = resolveActiveAuraTarget();
        if (rotationTarget == null) {
            resetRotationState();
            return;
        }

        Vec3d aimPoint = resolveFullHitboxAimDriftPoint(rotationTarget);
        stepRotation(aimPoint);
    }

    // --- Dış Modüller İçin Metotlar ---

    public boolean isRocketBusy() {
        return rocketStep != RocketStep.IDLE;
    }

    public boolean isPostFireworkWindow(long windowMs) {
        if (lastRocketMs <= 0L) return false;
        long elapsed = System.currentTimeMillis() - lastRocketMs;
        return elapsed >= 0L && elapsed <= Math.max(0L, windowMs);
    }

    public void notifyAttackPerformed() {
        long baseMs = fireworkDelay.get().longValue() * 100L;
        long shiftBack = Math.max(250L, baseMs - 350L);
        this.lastRocketMs = Math.max(this.lastRocketMs, System.currentTimeMillis() - shiftBack);
    }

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

    // --- Hedef Çözümleme ---

    private LivingEntity resolveActiveAuraTarget() {
        if (Manager.FUNCTION_MANAGER == null || Manager.FUNCTION_MANAGER.attackAura == null) {
            return null;
        }
        var aura = Manager.FUNCTION_MANAGER.attackAura;
        if (!aura.isState()) {
            return null;
        }
        LivingEntity t = aura.target;
        return isValidLivingTarget(t) ? t : null;
    }

    private LivingEntity resolveFireworkTarget() {
        LivingEntity auraTarget = resolveActiveAuraTarget();
        if (auraTarget != null) {
            return auraTarget;
        }

        if (Manager.SYNC_MANAGER == null || Manager.SYNC_MANAGER.getEntities() == null) {
            return null;
        }

        LivingEntity nearest = null;
        double bestDistSq = SCAN_RANGE * SCAN_RANGE;

        for (Entity entity : Manager.SYNC_MANAGER.getEntities()) {
            if (!(entity instanceof LivingEntity living)) continue;
            if (!isValidLivingTarget(living)) continue;

            double distSq = mc.player.squaredDistanceTo(living);
            if (distSq <= bestDistSq) {
                bestDistSq = distSq;
                nearest = living;
            }
        }

        return nearest;
    }

    private boolean isValidLivingTarget(LivingEntity entity) {
        if (mc.player == null || entity == null || entity == mc.player) return false;
        if (!entity.isAlive() || entity.isDead()) return false;
        if (entity instanceof ArmorStandEntity) return false;
        if (entity instanceof VillagerEntity || entity instanceof MobEntity || entity instanceof AnimalEntity || entity instanceof Monster) {
            return false;
        }
        if (Manager.FUNCTION_MANAGER != null && Manager.FUNCTION_MANAGER.antiBot != null
                && Manager.FUNCTION_MANAGER.antiBot.check(entity)) {
            return false;
        }
        if (entity instanceof PlayerEntity pe && Manager.FRIEND_MANAGER != null
                && Manager.FRIEND_MANAGER.isFriend(pe.getName().getString())) {
            return false;
        }
        return true;
    }

    // --- Ayarsız AimDrift + Full Hitbox + Predict ---

    private Vec3d resolveFullHitboxAimDriftPoint(LivingEntity target) {
        Box fullBox = target.getBoundingBox();
        Vec3d center = fullBox.getCenter();

        aimDrift.setTarget(target);
        Vec3d drifted = aimDrift.getDriftPosition(target, true);
        Vec3d basePoint = (drifted != null) ? drifted : center;

        Vec3d clampedDrift = clampToFullHitbox(basePoint, fullBox, center, FIXED_HITBOX_PAD);
        Vec3d predictedPoint = applyPredictOffset(target, clampedDrift);
        return clampToFullHitbox(predictedPoint, fullBox, center, FIXED_HITBOX_PAD);
    }

    private Vec3d applyPredictOffset(LivingEntity target, Vec3d basePoint) {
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
        double nearScale = MathHelper.clamp((dist - 2.2) / 5.5, 0.25, 1.0);

        float ticks = predictTicks.get().floatValue();
        float longFactor = predictLong.get().floatValue();

        Vec3d shortLead = instVel.multiply(ticks * 0.65);
        Vec3d longLead = new Vec3d(
                instVel.x * (0.35 * longFactor),
                instVel.y * (0.35 * longFactor) * 0.65,
                instVel.z * (0.35 * longFactor)
        ).multiply(ticks * 0.5);

        Vec3d relComp = new Vec3d(
                (instVel.x - playerVel.x * 0.15) * 0.15,
                instVel.y * 0.10,
                (instVel.z - playerVel.z * 0.15) * 0.15
        );

        return basePoint.add(shortLead.add(longLead).add(relComp).multiply(nearScale));
    }

    private Vec3d clampToFullHitbox(Vec3d point, Box box, Vec3d fallbackCenter, double pad) {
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

    private void stepRotation(Vec3d aimPos) {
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

        float yawFactor = MathHelper.clamp(0.32f + (Math.abs(diffYaw) / 110.0f) * 0.24f, 0.28f, 0.56f);
        float pitchFactor = MathHelper.clamp(0.26f + (Math.abs(diffPitch) / 55.0f) * 0.22f, 0.24f, 0.48f);

        float targetYawStep = MathHelper.clamp(diffYaw * yawFactor, -44f, 44f);
        float targetPitchStep = MathHelper.clamp(diffPitch * pitchFactor, -24f, 24f);

        float accelCap = 9.5f;
        float nextYawStep = MathHelper.clamp(targetYawStep, lastYawStep - accelCap, lastYawStep + accelCap);
        float nextPitchStep = MathHelper.clamp(targetPitchStep, lastPitchStep - (accelCap * 0.7f), lastPitchStep + (accelCap * 0.7f));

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

        return yawDiff <= 40.0f && pitchDiff <= 28.0f;
    }

    private double distanceToBox(Vec3d point, Box box) {
        double dx = Math.max(Math.max(box.minX - point.x, 0.0), point.x - box.maxX);
        double dy = Math.max(Math.max(box.minY - point.y, 0.0), point.y - box.maxY);
        double dz = Math.max(Math.max(box.minZ - point.z, 0.0), point.z - box.maxZ);
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    // --- Silent Fişek ---

    private void syncWeaponCooldownProtection() {
        if (mc.player == null) {
            preserveCooldownActive = false;
            return;
        }
        preserveCooldownActive = (rocketStep != RocketStep.IDLE);
    }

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

    private void tickSilentFirework(LivingEntity target) {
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

                if (mc.player.getOffHandStack().isOf(Items.FIREWORK_ROCKET)) {
                    mc.interactionManager.interactItem(mc.player, Hand.OFF_HAND);
                    mc.player.swingHand(Hand.OFF_HAND);
                    lastRocketMs = now;
                    currentCycleDelayMs = computeNextDelayMs();
                    return;
                }

                int foundSlot = findFireworkSlotInHotbar();
                if (foundSlot == -1) return;

                activeClientSlot = mc.player.getInventory().selectedSlot;
                rocketSlot = foundSlot;

                if (mc.getNetworkHandler() != null && foundSlot != activeClientSlot) {
                    mc.getNetworkHandler().sendPacket(new UpdateSelectedSlotC2SPacket(foundSlot));
                    stepTimestamp = now;
                    rocketStep = RocketStep.PACKET_SWITCHED;
                } else {
                    mc.interactionManager.interactItem(mc.player, Hand.MAIN_HAND);
                    mc.player.swingHand(Hand.MAIN_HAND);
                    lastRocketMs = now;
                    currentCycleDelayMs = computeNextDelayMs();
                }
            }

            case PACKET_SWITCHED -> {
                if (mc.getNetworkHandler() == null) {
                    abortRocketSequence();
                    return;
                }
                mc.interactionManager.interactItem(mc.player, Hand.MAIN_HAND);
                mc.player.swingHand(Hand.MAIN_HAND);
                lastRocketMs = now;
                currentCycleDelayMs = computeNextDelayMs();
                stepTimestamp = now;
                rocketStep = RocketStep.USED_WAIT_RESTORE;
            }

            case USED_WAIT_RESTORE -> {
                long returnJitter = ThreadLocalRandom.current().nextLong(5L, 30L);
                if (now - stepTimestamp >= returnDelayMs.get().longValue() + returnJitter) {
                    if (mc.getNetworkHandler() != null && activeClientSlot >= 0 && activeClientSlot <= 8) {
                        mc.getNetworkHandler().sendPacket(new UpdateSelectedSlotC2SPacket(activeClientSlot));
                    }
                    activeClientSlot = -1;
                    rocketSlot = -1;
                    rocketStep = RocketStep.IDLE;
                }
            }
        }
    }

    private void abortRocketSequence() {
        if (mc != null && mc.getNetworkHandler() != null && activeClientSlot >= 0 && activeClientSlot <= 8) {
                        mc.getNetworkHandler().sendPacket(new UpdateSelectedSlotC2SPacket(activeClientSlot));
        }
        activeClientSlot = -1;
        rocketSlot = -1;
        preserveCooldownActive = false;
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
