package ru.levin.modules.movement;

import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.FireworkRocketItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.util.Hand;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import ru.levin.events.Event;
import ru.levin.events.impl.EventUpdate;
import ru.levin.modules.Function;
import ru.levin.modules.FunctionAnnotation;
import ru.levin.modules.Type;
import ru.levin.modules.setting.BooleanSetting;
import ru.levin.modules.setting.ModeSetting;
import ru.levin.modules.setting.SliderSetting;
import ru.levin.util.player.TimerUtil;

import java.util.Comparator;
import java.util.concurrent.ThreadLocalRandom;

@SuppressWarnings("All")
@FunctionAnnotation(
    name = "ElytraTarget",
    keywords = {"ElytraTarget", "TuxKopter", "Legit", "Nuke", "Elytra"},
    type = Type.Move,
    desc = "TuxKopter ve Legit modlarina sahip Elytra hedef ve vurus modulu"
)
public class ElytraTarget extends Function {

    private enum NukePhase {
        NONE,
        RETREAT_BOOST,
        RETURN_STRIKE
    }

    public final ModeSetting mode = new ModeSetting("Mod", "Legit", "Legit", "TuxKopter", "SoulIntercept");

    // --- Hedef ve Menzil Ayarlari ---
    private final SliderSetting scanRange      = new SliderSetting("Hedef Menzili", 48f, 10f, 96f, 1f);
    private final SliderSetting attackRange    = new SliderSetting("Vurus Menzili", 3.05f, 2.5f, 4.5f, 0.05f);
    private final SliderSetting noRocketDist   = new SliderSetting("Fisek Kesme Mesafesi", 5.0f, 3.0f, 10.0f, 0.5f, () -> mode.is("Legit"));

    // --- Fisek Ayarlari ---
    private final BooleanSetting autoFirework  = new BooleanSetting("Oto Fisek", true);
    private final BooleanSetting silentSlot    = new BooleanSetting("Sessiz Fisek Slotu", true, autoFirework::get);
    private final SliderSetting fireworkDelay  = new SliderSetting("Fisek Bekleme (ms)", 950f, 450f, 2200f, 25f, autoFirework::get);
    private final SliderSetting fireworkJitter = new SliderSetting("Fisek Sapma (ms)", 140f, 0f, 400f, 10f, autoFirework::get);

    // --- Legit 1-8 HP Sasirtip Geri Donus Ayarlari ---
    private final BooleanSetting lowHpNuke     = new BooleanSetting("1-8 HP Sasirtip Donus", true, () -> mode.is("Legit"));
    private final SliderSetting minNukeHp      = new SliderSetting("Min Can (HP)", 1.0f, 0.5f, 6.0f, 0.5f, () -> mode.is("Legit") && lowHpNuke.get());
    private final SliderSetting maxNukeHp      = new SliderSetting("Max Can (HP)", 8.0f, 2.0f, 14.0f, 0.5f, () -> mode.is("Legit") && lowHpNuke.get());
    private final SliderSetting retreatDist    = new SliderSetting("Uzaklasma Mesafesi", 7.5f, 6.0f, 10.0f, 0.5f, () -> mode.is("Legit") && lowHpNuke.get());
    private final SliderSetting pitchLift      = new SliderSetting("Tirmanma Acisi", -24f, -60f, 0f, 1f, () -> mode.is("Legit") && lowHpNuke.get());

    // --- Donus ve Hedef ---
    private final SliderSetting yawSpeed       = new SliderSetting("Yaw Hizi", 34f, 8f, 90f, 1f);
    private final SliderSetting pitchSpeed     = new SliderSetting("Pitch Hizi", 15f, 4f, 45f, 1f);
    private final BooleanSetting onlyPlayers   = new BooleanSetting("Sadece Oyuncular", true);

    private final TimerUtil fireworkTimer = new TimerUtil();
    private final TimerUtil attackTimer   = new TimerUtil();
    private final TimerUtil phaseTimer    = new TimerUtil();

    private LivingEntity currentTarget = null;
    private NukePhase nukePhase = NukePhase.NONE;
    private long nextFireworkDelayMs = 950L;
    private long lastFireworkTimeMs = 0L;
    private int sideSign = 1;

    public ElytraTarget() {
        addSettings(
                mode,
                scanRange,
                attackRange,
                noRocketDist,
                autoFirework,
                silentSlot,
                fireworkDelay,
                fireworkJitter,
                lowHpNuke,
                minNukeHp,
                maxNukeHp,
                retreatDist,
                pitchLift,
                yawSpeed,
                pitchSpeed,
                onlyPlayers
        );
    }

    @Override
    public void onEnable() {
        resetState();
        super.onEnable();
    }

    @Override
    public void onDisable() {
        resetState();
        super.onDisable();
    }

    private void resetState() {
        currentTarget = null;
        nukePhase = NukePhase.NONE;
        fireworkTimer.reset();
        attackTimer.reset();
        phaseTimer.reset();
        rollNextFireworkDelay();
    }

    private void rollNextFireworkDelay() {
        long base = fireworkDelay.get().longValue();
        long jitter = fireworkJitter.get().longValue();
        if (jitter <= 0L) {
            nextFireworkDelayMs = Math.max(250L, base);
            return;
        }
        long delta = ThreadLocalRandom.current().nextLong(-jitter, jitter + 1L);
        nextFireworkDelayMs = Math.max(250L, base + delta);
    }

    public boolean isPostFireworkWindow(long windowMs) {
        return lastFireworkTimeMs > 0L && (System.currentTimeMillis() - lastFireworkTimeMs) <= windowMs;
    }

    @Override
    public void onEvent(Event event) {
        if (mc.player == null || mc.world == null || mc.interactionManager == null) return;
        if (!(event instanceof EventUpdate)) return;

        if (!mc.player.isGliding() || mc.player.isDead()) {
            nukePhase = NukePhase.NONE;
            return;
        }

        currentTarget = findTarget();
        if (currentTarget == null || !currentTarget.isAlive()) {
            nukePhase = NukePhase.NONE;
            return;
        }

        double dist = mc.player.distanceTo(currentTarget);

        if (mode.is("Legit")) {
            runLegitMode(currentTarget, dist);
        } else {
            nukePhase = NukePhase.NONE;
            runStandardMode(currentTarget, dist, mode.is("SoulIntercept"));
        }
    }

    private void runLegitMode(LivingEntity target, double dist) {
        float targetHp = target.getHealth();
        updateNukeState(target, dist, targetHp);

        if (nukePhase == NukePhase.RETREAT_BOOST) {
            handleRetreatBoost(target);
            return;
        }

        aimAtPosition(target.getEyePos(), nukePhase == NukePhase.RETURN_STRIKE);

        if (dist > noRocketDist.get().doubleValue()) {
            tryUseFirework(false);
        }

        if (dist <= attackRange.get().doubleValue()) {
            tryAttackTarget(target);
        }
    }

    private void runStandardMode(LivingEntity target, double dist, boolean softLead) {
        Vec3d vel = target.getVelocity();
        double lead = softLead ? 2.5 : 3.5;
        Vec3d aimPos = target.getEyePos().add(vel.x * lead, vel.y * (lead * 0.35), vel.z * lead);

        aimAtPosition(aimPos, false);
        tryUseFirework(false);

        if (dist <= attackRange.get().doubleValue()) {
            tryAttackTarget(target);
        }
    }

    private void updateNukeState(LivingEntity target, double dist, float targetHp) {
        if (!lowHpNuke.get()) {
            nukePhase = NukePhase.NONE;
            return;
        }

        float minHp = Math.min(minNukeHp.get().floatValue(), maxNukeHp.get().floatValue());
        float maxHp = Math.max(minNukeHp.get().floatValue(), maxNukeHp.get().floatValue());
        boolean inNukeHpRange = targetHp >= minHp && targetHp <= maxHp;

        if (nukePhase == NukePhase.NONE) {
            if (inNukeHpRange && dist <= Math.max(noRocketDist.get().doubleValue() + 1.5, 6.5)) {
                nukePhase = NukePhase.RETREAT_BOOST;
                phaseTimer.reset();
            }
        } else if (nukePhase == NukePhase.RETREAT_BOOST) {
            double targetRetreat = MathHelper.clamp(retreatDist.get().doubleValue(), 6.0, 10.0);
            if (!inNukeHpRange) {
                nukePhase = NukePhase.NONE;
            } else if (dist >= targetRetreat || phaseTimer.hasTimeElapsed(750L)) {
                nukePhase = NukePhase.RETURN_STRIKE;
                phaseTimer.reset();
            }
        } else if (nukePhase == NukePhase.RETURN_STRIKE) {
            if (!inNukeHpRange || dist <= attackRange.get().doubleValue() + 1.0 || phaseTimer.hasTimeElapsed(1500L)) {
                nukePhase = NukePhase.NONE;
            }
        }
    }

    private void handleRetreatBoost(LivingEntity target) {
        Vec3d delta = target.getPos().subtract(mc.player.getPos());
        float awayYaw = (float) Math.toDegrees(Math.atan2(-delta.x, delta.z)) + 180f;
        float liftPitch = pitchLift.get().floatValue();

        aimAngles(awayYaw, liftPitch, true);
        tryUseFirework(true);
    }

    private void tryUseFirework(boolean forceBoost) {
        if (!autoFirework.get()) return;
        long requiredDelay = forceBoost ? 180L : nextFireworkDelayMs;
        if (!fireworkTimer.hasTimeElapsed(requiredDelay)) return;

        int hotbarSlot = findFireworkHotbarSlot();
        if (hotbarSlot == -1) return;

        int prevSlot = mc.player.getInventory().selectedSlot;
        boolean switched = false;

        if (prevSlot != hotbarSlot) {
            mc.player.getInventory().selectedSlot = hotbarSlot;
            if (silentSlot.get()) {
                mc.getNetworkHandler().sendPacket(new UpdateSelectedSlotC2SPacket(hotbarSlot));
            }
            switched = true;
        }

        mc.interactionManager.interactItem(mc.player, Hand.MAIN_HAND);
        mc.player.swingHand(Hand.MAIN_HAND);

        if (switched && silentSlot.get()) {
            mc.player.getInventory().selectedSlot = prevSlot;
            mc.getNetworkHandler().sendPacket(new UpdateSelectedSlotC2SPacket(prevSlot));
        }

        lastFireworkTimeMs = System.currentTimeMillis();
        fireworkTimer.reset();
        rollNextFireworkDelay();
    }

    private void tryAttackTarget(LivingEntity target) {
        if (mc.player.getAttackCooldownProgress(0.5f) < 0.90f) return;
        if (!attackTimer.hasTimeElapsed(85L)) return;

        mc.interactionManager.attackEntity(mc.player, target);
        mc.player.swingHand(Hand.MAIN_HAND);
        attackTimer.reset();
        sideSign = -sideSign;
    }

    private void aimAtPosition(Vec3d targetPos, boolean fastReturn) {
        Vec3d eyePos = mc.player.getEyePos();
        double dx = targetPos.x - eyePos.x;
        double dy = targetPos.y - eyePos.y;
        double dz = targetPos.z - eyePos.z;
        double horizDist = Math.sqrt(dx * dx + dz * dz);

        float desiredYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float desiredPitch = (float) Math.toDegrees(-Math.atan2(dy, horizDist));
        aimAngles(desiredYaw, desiredPitch, fastReturn);
    }

    private void aimAngles(float desiredYaw, float desiredPitch, boolean fastBoost) {
        float currentYaw = mc.player.getYaw();
        float currentPitch = mc.player.getPitch();

        float yawDiff = MathHelper.wrapDegrees(desiredYaw - currentYaw);
        float pitchDiff = MathHelper.wrapDegrees(desiredPitch - currentPitch);

        float mult = fastBoost ? 1.45f : 1.0f;
        float maxY = yawSpeed.get().floatValue() * mult;
        float maxP = pitchSpeed.get().floatValue() * mult;

        float stepYaw = MathHelper.clamp(yawDiff, -maxY, maxY);
        float stepPitch = MathHelper.clamp(pitchDiff, -maxP, maxP);

        mc.player.setYaw(currentYaw + stepYaw);
        mc.player.setPitch(MathHelper.clamp(currentPitch + stepPitch, -89.9f, 89.9f));
    }

    private int findFireworkHotbarSlot() {
        for (int i = 0; i < 9; i++) {
            ItemStack stack = mc.player.getInventory().getStack(i);
            if (!stack.isEmpty() && (stack.isOf(Items.FIREWORK_ROCKET) || stack.getItem() instanceof FireworkRocketItem)) {
                return i;
            }
        }
        return -1;
    }

    private LivingEntity findTarget() {
        double maxRange = scanRange.get().doubleValue();
        return mc.world.getEntitiesByClass(LivingEntity.class, mc.player.getBoundingBox().expand(maxRange), entity -> {
            if (entity == null || entity == mc.player || !entity.isAlive() || entity.isSpectator()) return false;
            if (onlyPlayers.get() && !(entity instanceof PlayerEntity)) return false;
            return mc.player.distanceTo(entity) <= maxRange;
        }).stream().min(Comparator.comparingDouble(entity -> mc.player.distanceTo(entity))).orElse(null);
    }
}
