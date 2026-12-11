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
import ru.levin.util.player.InventoryUtil;
import ru.levin.util.player.TimerUtil;

import java.util.concurrent.ThreadLocalRandom;

@SuppressWarnings("All")
@FunctionAnnotation(name = "ElytraTarget", desc = "Tux-style front intercept and drag elytra target with full hitbox center lock and Legit low-HP slingshot", type = Type.Move)
public class ElytraTarget extends Function {

    private enum NukePhase {
        NONE,
        RETREAT_BOOST,
        RETURN_STRIKE
    }

    public final ModeSetting mode = new ModeSetting("Mode", "Legit", "Legit", "TuxKopter", "SoulIntercept", "Normal");

    // --- Aim / Front Intercept & Drag ---
    private final SliderSetting predictTicks  = new SliderSetting("Lead Ticks", 3.50f, 0.5f, 8.0f, 0.25f);
    private final SliderSetting cutAheadLead  = new SliderSetting("Front Cut Lead", 0.75f, 0.0f, 2.2f, 0.05f);
    private final BooleanSetting frontDrag    = new BooleanSetting("Front Momentum Drag", true, () -> mode.is("TuxKopter"));
    private final SliderSetting dragStrength  = new SliderSetting("Drag Intensity", 0.22f, 0.0f, 0.65f, 0.02f, () -> mode.is("TuxKopter") && frontDrag.get());
    private final BooleanSetting intercept    = new BooleanSetting("Dynamic Intercept", true);
    private final SliderSetting overshoot     = new SliderSetting("Overshoot", 0.40f, 0.0f, 2.0f, 0.05f);
    private final SliderSetting sideOffset    = new SliderSetting("Side Cut Offset", 0.20f, 0.0f, 1.6f, 0.05f);
    public final BooleanSetting prefer        = new BooleanSetting("Swap Side On Hit", true);

    // --- Legit (5 Blok Kesme + 1-8 HP 7-8 Blok Uzaklasip Donus) ---
    private final SliderSetting noRocketDist  = new SliderSetting("No Rocket Dist", 5.0f, 3.0f, 10.0f, 0.5f, () -> mode.is("Legit"));
    private final BooleanSetting lowHpNuke    = new BooleanSetting("1-8 HP Retaliate Nuke", true, () -> mode.is("Legit"));
    private final SliderSetting minNukeHp     = new SliderSetting("Min Nuke HP", 1.0f, 0.5f, 6.0f, 0.5f, () -> mode.is("Legit") && lowHpNuke.get());
    private final SliderSetting maxNukeHp     = new SliderSetting("Max Nuke HP", 8.0f, 2.0f, 14.0f, 0.5f, () -> mode.is("Legit") && lowHpNuke.get());
    private final SliderSetting retreatDist   = new SliderSetting("Retreat Dist", 7.5f, 6.0f, 10.0f, 0.5f, () -> mode.is("Legit") && lowHpNuke.get());
    private final SliderSetting liftPitch     = new SliderSetting("Retreat Pitch", -24f, -60f, 0f, 1f, () -> mode.is("Legit") && lowHpNuke.get());

    // --- Rotation (Hitbox Center Lock) ---
    private final BooleanSetting bodyDrift    = new BooleanSetting("Body Drift", false);
    private final SliderSetting minYawSpeed   = new SliderSetting("Min Yaw Speed", 24f, 5f, 50f, 1f);
    private final SliderSetting maxYawSpeed   = new SliderSetting("Max Yaw Speed", 56f, 15f, 95f, 1f);
    private final SliderSetting maxPitchSpeed = new SliderSetting("Max Pitch Speed", 24f, 2f, 45f, 1f);

    // --- Zero Ghost Guard ---
    private final BooleanSetting ghostGuard   = new BooleanSetting("Zero Ghost Guard", true);
    private final SliderSetting hitReach      = new SliderSetting("Hit Reach", 3.05f, 2.0f, 4.5f, 0.05f, () -> ghostGuard.get());
    private final SliderSetting hitMargin     = new SliderSetting("Hit Margin", 0.02f, 0.0f, 1.0f, 0.02f, () -> ghostGuard.get());

    // --- Firework ---
    private final BooleanSetting firework       = new BooleanSetting("Auto Firework", true);
    private final BooleanSetting silentFirework = new BooleanSetting("Silent Firework", true, () -> firework.get());
    private final BooleanSetting smartBoost     = new BooleanSetting("Smart Boost", true, () -> firework.get());
    private final SliderSetting fireworkDelay   = new SliderSetting("Firework Delay (ms)", 920f, 430f, 2500f, 50f, () -> firework.get());
    private final SliderSetting fireworkJitter  = new SliderSetting("Firework Jitter (ms)", 125f, 0f, 400f, 10f, () -> firework.get());

    public boolean trueFireWork = false;

    private final TimerUtil fireworkTimer = new TimerUtil();
    private final TimerUtil nukePhaseTimer = new TimerUtil();
    private long jitterMs = 0L;
    private long trueSince = 0L;
    private long lastFireworkMs = 0L;
    private long lastFireworkTickMs = 0L;
    private long passThroughUntilMs = 0L;
    private int pendingReturnSlot = -1;
    private long restoreSlotAtMs = 0L;
    private LivingEntity trackedTarget = null;
    private NukePhase nukePhase = NukePhase.NONE;
    private int sideSign = 1;
    private float prevYawStep = 0f;
    private float prevPitchStep = 0f;
    private final AimDrift aimDrift = new AimDrift();

    public ElytraTarget() {
        addSettings(
                mode, predictTicks, cutAheadLead, frontDrag, dragStrength, intercept, overshoot, sideOffset, prefer,
                noRocketDist, lowHpNuke, minNukeHp, maxNukeHp, retreatDist, liftPitch,
                bodyDrift, minYawSpeed, maxYawSpeed, maxPitchSpeed,
                ghostGuard, hitReach, hitMargin,
                firework, silentFirework, smartBoost, fireworkDelay, fireworkJitter
        );
    }

    @Override
    public void onEnable() {
        trackedTarget = null;
        nukePhase = NukePhase.NONE;
        trueFireWork = false;
        trueSince = 0L;
        lastFireworkMs = 0L;
        lastFireworkTickMs = 0L;
        passThroughUntilMs = 0L;
        pendingReturnSlot = -1;
        restoreSlotAtMs = 0L;
        prevYawStep = 0f;
        prevPitchStep = 0f;
        jitterMs = rollJitter();
        fireworkTimer.reset();
        nukePhaseTimer.reset();
        super.onEnable();
    }

    @Override
    public void onDisable() {
        flushPendingSlotReturn();
        aimDrift.setTarget(null);
        trackedTarget = null;
        nukePhase = NukePhase.NONE;
        trueFireWork = false;
        passThroughUntilMs = 0L;
        prevYawStep = 0f;
        prevPitchStep = 0f;
        super.onDisable();
    }

    @Override
    public void onEvent(Event event) {
        if (mc.player == null || mc.world == null) return;
        if (!(event instanceof EventUpdate)) return;

        trackedTarget = Manager.FUNCTION_MANAGER.attackAura != null
                ? Manager.FUNCTION_MANAGER.attackAura.target
                : null;

        if (!mc.player.isGliding()) {
            nukePhase = NukePhase.NONE;
            flushPendingSlotReturn();
            return;
        }

        long now = System.currentTimeMillis();
        if (pendingReturnSlot != -1 && now >= restoreSlotAtMs) {
            int returnSlot = pendingReturnSlot;
            pendingReturnSlot = -1;
            restoreSlotAtMs = 0L;
            if (mc.player.getInventory().selectedSlot != returnSlot) {
                sendSlotPacket(returnSlot);
            }
        }

        if (mode.is("Legit")) {
            updateLegitNukeState(trackedTarget);
        } else {
            nukePhase = NukePhase.NONE;
        }

        if (mode.is("TuxKopter") && frontDrag.get() && trackedTarget != null) {
            applyFrontDrag(trackedTarget);
        }
        if (firework.get() && mc.currentScreen == null) {
            handleFirework(trackedTarget);
        }
    }

    private void updateLegitNukeState(LivingEntity target) {
        if (target == null || !target.isAlive() || target.isDead() || !lowHpNuke.get()) {
            nukePhase = NukePhase.NONE;
            return;
        }

        float hp = target.getHealth();
        float minHp = Math.min(minNukeHp.get().floatValue(), maxNukeHp.get().floatValue());
        float maxHp = Math.max(minNukeHp.get().floatValue(), maxNukeHp.get().floatValue());
        boolean inHpRange = hp >= minHp && hp <= maxHp;
        double dist = mc.player.distanceTo(target);

        if (nukePhase == NukePhase.NONE) {
            if (inHpRange && dist <= Math.max(noRocketDist.get().doubleValue() + 1.5, 6.5)) {
                nukePhase = NukePhase.RETREAT_BOOST;
                nukePhaseTimer.reset();
                trueFireWork = true;
                trueSince = System.currentTimeMillis();
            }
        } else if (nukePhase == NukePhase.RETREAT_BOOST) {
            double targetRetreat = MathHelper.clamp(retreatDist.get().doubleValue(), 6.0, 10.0);
            if (!inHpRange) {
                nukePhase = NukePhase.NONE;
            } else if (dist >= targetRetreat || nukePhaseTimer.hasTimeElapsed(750L)) {
                nukePhase = NukePhase.RETURN_STRIKE;
                nukePhaseTimer.reset();
            }
        } else if (nukePhase == NukePhase.RETURN_STRIKE) {
            if (!inHpRange || dist <= hitReach.get().doubleValue() + 1.0 || nukePhaseTimer.hasTimeElapsed(1500L)) {
                nukePhase = NukePhase.NONE;
            }
        }
    }

    // ------------------------------------------------------------------ front drag (tuxkopter style)

    private void applyFrontDrag(LivingEntity target) {
        double ahead = isAhead(target);
        double dist = boxDistance(mc.player.getEyePos(), target.getBoundingBox());
        if (ahead > 0.20 && dist <= 4.2 && !isPostFireworkWindow(150L)) {
            Vec3d vel = mc.player.getVelocity();
            double factor = MathHelper.clamp(1.0 - dragStrength.get().doubleValue(), 0.45, 0.99);
            mc.player.setVelocity(vel.x * factor, vel.y, vel.z * factor);
        }
    }

    // ------------------------------------------------------------------ firework

    public void markFireworkUsed() {
        long now = System.currentTimeMillis();
        this.lastFireworkMs = now;
        this.lastFireworkTickMs = now;
    }

    public boolean isPostFireworkWindow(long windowMs) {
        return lastFireworkMs > 0L && (System.currentTimeMillis() - lastFireworkMs) <= windowMs;
    }

    private void handleFirework(LivingEntity target) {
        long now = System.currentTimeMillis();
        boolean isRetreatBoost = mode.is("Legit") && nukePhase == NukePhase.RETREAT_BOOST && target != null;
        long minTickGap = isRetreatBoost ? 180L : 420L;
        if (now - lastFireworkTickMs < minTickGap) return;

        if (trueFireWork) {
            if (trueSince == 0L) trueSince = now;
            if (now - trueSince > 400L) { trueFireWork = false; trueSince = 0L; }
        }

        if (!fireworkTimer.hasTimeElapsed(minTickGap)) return;

        double dist = target != null ? mc.player.getEyePos().distanceTo(target.getBoundingBox().getCenter()) : 99.0;

        if (mode.is("Legit") && target != null && !isRetreatBoost && dist <= noRocketDist.get().doubleValue()) {
            return;
        }

        double cooldown = mc.player.getAttackCooldownProgress(0.5f);
        boolean cooldownSafe = isRetreatBoost || target == null || cooldown < 0.35 || dist > hitReach.get().doubleValue() + 1.6;
        if (!cooldownSafe) return;

        boolean losing = false;
        if (smartBoost.get() && target != null && dist > 6.0) {
            double mySpeed = mc.player.getVelocity().length();
            double targetSpeed = motion(target).length();
            losing = mySpeed < targetSpeed + 0.04;
        }

        boolean timerReady = fireworkTimer.hasTimeElapsed(Math.max(450L, fireworkDelay.get().longValue() + jitterMs));

        if (isRetreatBoost || (trueFireWork && cooldown < 0.25) || losing || timerReady) {
            useFirework();
            markFireworkUsed();
            fireworkTimer.reset();
            jitterMs = rollJitter();
            trueFireWork = false;
            trueSince = 0L;
        }
    }

    private int findFireworkHotbarSlot() {
        if (mc.player == null) return -1;
        for (int i = 0; i < 9; i++) {
            if (mc.player.getInventory().getStack(i).isOf(Items.FIREWORK_ROCKET)) {
                return i;
            }
        }
        return -1;
    }

    private void sendSlotPacket(int slot) {
        if (mc.player == null || mc.getNetworkHandler() == null) return;
        if (slot < 0 || slot > 8) return;
        mc.player.getInventory().selectedSlot = slot;
        mc.getNetworkHandler().sendPacket(new UpdateSelectedSlotC2SPacket(slot));
    }

    private void flushPendingSlotReturn() {
        if (pendingReturnSlot == -1) return;
        int returnSlot = pendingReturnSlot;
        pendingReturnSlot = -1;
        restoreSlotAtMs = 0L;
        if (mc.player != null && mc.player.getInventory().selectedSlot != returnSlot) {
            sendSlotPacket(returnSlot);
        }
    }

    private void useFirework() {
        if (mc.player == null || mc.interactionManager == null) return;

        int slot = findFireworkHotbarSlot();
        int original = mc.player.getInventory().selectedSlot;

        if (!silentFirework.get() || slot == -1) {
            InventoryUtil.inventorySwapClick2(Items.FIREWORK_ROCKET, true, false);
            return;
        }

        if (slot != original) {
            sendSlotPacket(slot);
            pendingReturnSlot = original;
            restoreSlotAtMs = System.currentTimeMillis() + ThreadLocalRandom.current().nextLong(45L, 76L);
        }

        mc.interactionManager.interactItem(mc.player, Hand.MAIN_HAND);
        mc.player.swingHand(Hand.MAIN_HAND);
    }

    private long rollJitter() {
        int j = fireworkJitter.get().intValue();
        if (j <= 0) return 0L;
        return ThreadLocalRandom.current().nextInt(-j, j + 1);
    }

    // ------------------------------------------------------------------ zero ghost hit guard

    public void nextPhase(LivingEntity target) {
        if (!prefer.get()) return;
        sideSign = -sideSign;
    }

    public boolean isHitSafe(LivingEntity target) {
        if (mode.is("Legit") && nukePhase == NukePhase.RETREAT_BOOST) return false;
        if (mc.player == null || target == null) return false;
        if (!ghostGuard.get()) return true;

        double limit = Math.min(3.15, hitReach.get().doubleValue() + 0.10) - hitMargin.get().doubleValue();

        Vec3d eye = mc.player.getEyePos();
        Vec3d eyeNext = eye.add(mc.player.getVelocity());
        Box box = target.getBoundingBox().expand(0.08);
        Box boxNext = box.offset(motion(target));

        double nowDist = boxDistance(eye, box);
        double nextDist = boxDistance(eyeNext, boxNext);
        double centerDist = eye.distanceTo(box.getCenter());

        return nowDist <= limit || nextDist <= limit || centerDist <= limit;
    }

    public boolean canHitInFlight(LivingEntity target, double attackRange) {
        if (mc.player == null || target == null || !target.isAlive() || target.isDead()) return false;
        if (mode.is("Legit") && nukePhase == NukePhase.RETREAT_BOOST) return false;

        double clampedRange = Math.min(Math.max(attackRange, 3.0), 3.15);
        double dist = boxDistance(mc.player.getEyePos(), target.getBoundingBox().expand(0.08));
        if (dist > clampedRange) return false;

        if (!ghostGuard.get()) return true;

        double margin = isPostFireworkWindow(220L)
                ? Math.max(0.01, hitMargin.get().doubleValue() * 0.25)
                : hitMargin.get().doubleValue();
        double limit = Math.max(0.0, Math.min(clampedRange, hitReach.get().doubleValue() + 0.10) - margin);

        Vec3d eye = mc.player.getEyePos();
        Vec3d myVel = mc.player.getVelocity();
        Vec3d tVel = motion(target);

        Vec3d eyeMid = eye.add(myVel.multiply(0.5));
        Vec3d eyeNext = eye.add(myVel);

        Box box = target.getBoundingBox().expand(0.08);
        Box boxMid = box.offset(tVel.multiply(0.5));
        Box boxNext = box.offset(tVel);

        double dNow = boxDistance(eye, box);
        double dMid = boxDistance(eyeMid, boxMid);
        double dNext = boxDistance(eyeNext, boxNext);

        return Math.min(dNow, Math.min(dMid, dNext)) <= limit;
    }

    public boolean isPassThroughHitStable(LivingEntity target, double maxRange) {
        if (mc.player == null || target == null || !target.isAlive() || target.isDead()) return false;
        if (mode.is("Legit") && nukePhase == NukePhase.RETREAT_BOOST) return false;

        long now = System.currentTimeMillis();
        double effectiveMax = Math.min(Math.max(maxRange, 3.0), 3.15);

        Vec3d eye = mc.player.getEyePos();
        Vec3d myVel = mc.player.getVelocity();
        Vec3d tVel = motion(target);

        Box currBox = target.getBoundingBox().expand(0.08);
        Box predBox = currBox.offset(tVel);

        double currDist = boxDistance(eye, currBox);
        double predDist = boxDistance(eye.add(myVel), predBox);

        if (currDist <= effectiveMax || predDist <= effectiveMax) {
            passThroughUntilMs = Math.max(passThroughUntilMs, now + 220L);
            return true;
        }

        return now <= passThroughUntilMs;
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

    // ------------------------------------------------------------------ full hitbox center lock & intercept

    private Vec3d hitboxCenterAim(LivingEntity target, boolean attack) {
        Box box = target.getBoundingBox();
        Vec3d center = box.getCenter();
        double dist = mc.player.getEyePos().distanceTo(center);

        if (dist <= hitReach.get().doubleValue() + 0.55) {
            return center;
        }

        Vec3d tv = motion(target);
        Vec3d predicted = interceptPoint(target);
        Vec3d dir = flatDirection(target);
        double frontMult = mode.is("TuxKopter") ? 1.15 : 1.0;
        Vec3d cutAhead = dir.multiply((cutAheadLead.get().doubleValue() + overshoot.get().doubleValue() * 0.5) * frontMult);
        double sideScale = dist > 4.2 ? sideOffset.get().doubleValue() * sideSign : 0.0;
        Vec3d side = new Vec3d(-dir.z, 0, dir.x).multiply(sideScale);

        Vec3d aim = predicted.add(cutAhead).add(side).add(tv.multiply(overshoot.get().doubleValue() * 0.25));
        return aim.add(bodyOffset(target, attack));
    }

    public void overtakingElytra(LivingEntity target, boolean attack) {
        if (mc.player == null || target == null) return;

        if (mode.is("Legit") && nukePhase == NukePhase.RETREAT_BOOST) {
            Vec3d delta = target.getPos().subtract(mc.player.getPos());
            float awayYaw = (float) Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90.0F + 180.0F;
            float awayPitch = MathHelper.clamp(liftPitch.get().floatValue(), -89.9f, 89.9f);
            applyRawAngles(awayYaw, awayPitch, true);
            return;
        }

        applyRotation(hitboxCenterAim(target, attack));
    }

    public void targetDefault(LivingEntity target, boolean attack) {
        if (mc.player == null || target == null) return;
        if (mode.is("Legit") || mode.is("TuxKopter")) {
                        overtakingElytra(target, attack);
            return;
        }
        applyRotation(hitboxCenterAim(target, attack));
    }

    private Vec3d bodyOffset(LivingEntity target, boolean attacking) {
        if (!bodyDrift.get()) return new Vec3d(0, target.getHeight() * 0.5, 0);
        aimDrift.setTarget(target);
        return aimDrift.getDriftPosition(target, attacking).subtract(target.getPos());
    }

    private Vec3d interceptPoint(LivingEntity target) {
        Vec3d tv = motion(target);
        double t = predictTicks.get().doubleValue();
        if (intercept.get()) {
            double dist = mc.player.getEyePos().distanceTo(target.getBoundingBox().getCenter());
            double mySpeed = Math.max(mc.player.getVelocity().length(), 0.45);
            double leadBoost = 1.0 + (cutAheadLead.get().doubleValue() * 0.35);
            t = MathHelper.clamp((dist / mySpeed) * leadBoost, 0.4, t);
        }
        return target.getBoundingBox().getCenter().add(tv.multiply(t));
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

        float targetYaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0F;
        float targetPitch = MathHelper.clamp((float) -Math.toDegrees(Math.atan2(dy, hDist)), -89.9f, 89.9f);
        applyRawAngles(targetYaw, targetPitch, mode.is("Legit") && nukePhase == NukePhase.RETURN_STRIKE);
    }

    private void applyRawAngles(float targetYaw, float targetPitch, boolean fastReturn) {
        float currentYaw = Manager.ROTATION.getYaw();
        float currentPitch = Manager.ROTATION.getPitch();

        float deltaYaw = MathHelper.wrapDegrees(targetYaw - currentYaw);
        float deltaPitch = targetPitch - currentPitch;

        float absYaw = Math.abs(deltaYaw);
        float absPitch = Math.abs(deltaPitch);

        float speedMult = fastReturn ? 1.55f : 1.15f;
        float maxYaw = maxYawSpeed.get().floatValue() * speedMult;
        float maxPitch = maxPitchSpeed.get().floatValue() * speedMult;

        float wobble = 0.97f + ThreadLocalRandom.current().nextFloat() * 0.06f;
        float desiredYawStep = MathHelper.clamp(deltaYaw * (fastReturn ? 0.55f : 0.45f), -maxYaw, maxYaw) * wobble;
        float desiredPitchStep = MathHelper.clamp(deltaPitch * (fastReturn ? 0.48f : 0.40f), -maxPitch, maxPitch) * wobble;

        if (absYaw > 0.05f && Math.abs(desiredYawStep) < minYawSpeed.get().floatValue() * 0.50f) {
            desiredYawStep = Math.copySign(Math.min(absYaw, minYawSpeed.get().floatValue() * 0.50f), deltaYaw);
        }

        float maxYawAccel = fastReturn ? 20.0f : 15.0f;
        float maxPitchAccel = fastReturn ? 12.0f : 9.0f;
        desiredYawStep = MathHelper.clamp(desiredYawStep, prevYawStep - maxYawAccel, prevYawStep + maxYawAccel);
        desiredPitchStep = MathHelper.clamp(desiredPitchStep, prevPitchStep - maxPitchAccel, prevPitchStep + maxPitchAccel);

        float nextYaw = currentYaw + desiredYawStep;
        float nextPitch = MathHelper.clamp(currentPitch + desiredPitchStep, -89.9f, 89.9f);

        float gcd = getGcd();
        if (gcd > 0.0f) {
            float diffYaw = nextYaw - currentYaw;
            float diffPitch = nextPitch - currentPitch;
            nextYaw = currentYaw + Math.round(diffYaw / gcd) * gcd;
            nextPitch = MathHelper.clamp(currentPitch + Math.round(diffPitch / gcd) * gcd, -89.9f, 89.9f);
        }

        prevYawStep = nextYaw - currentYaw;
        prevPitchStep = nextPitch - currentPitch;

        float speedMag = Math.max(1.0f, (float) Math.hypot(prevYawStep, prevPitchStep));
        Manager.ROTATION.setSmooth(nextYaw, nextPitch, 1.85f, speedMag, Math.max(1.0f, Math.abs(prevPitchStep)), true);
    }

    private float getGcd() {
        double sens = mc.options.getMouseSensitivity().getValue();
        double f = sens * 0.6 + 0.2;
        return (float) (f * f * f * 1.2);
    }
}
