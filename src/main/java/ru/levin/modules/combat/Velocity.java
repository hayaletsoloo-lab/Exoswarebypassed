package ru.levin.modules.combat;

import net.minecraft.block.Blocks;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import ru.levin.events.Event;
import ru.levin.events.impl.EventUpdate;
import ru.levin.manager.Manager;
import ru.levin.modules.Function;
import ru.levin.modules.FunctionAnnotation;
import ru.levin.modules.Type;
import ru.levin.modules.movement.ElytraTarget;
import ru.levin.modules.setting.BooleanSetting;
import ru.levin.modules.setting.ModeSetting;
import ru.levin.modules.setting.SliderSetting;
import ru.levin.util.player.TimerUtil;

import java.util.concurrent.ThreadLocalRandom;

@SuppressWarnings("All")
@FunctionAnnotation(name = "Velocity", desc = "Cancel ve yerdeyken calisan AutoJumpReset bypass modulu", type = Type.Combat)
public class Velocity extends Function {

    public final ModeSetting mode = new ModeSetting("Mod", "AutoJumpReset", "Cancel", "AutoJumpReset");

    // --- Cancel Modu Ayarlari ---
    private final SliderSetting horizontal   = new SliderSetting("Yatay (%)", 75f, 0f, 100f, 1f, () -> mode.is("Cancel"));
    private final SliderSetting vertical     = new SliderSetting("Dikey (%)", 100f, 0f, 100f, 1f, () -> mode.is("Cancel"));
    private final BooleanSetting randomize   = new BooleanSetting("Dogal Sapma", true, () -> mode.is("Cancel"));
    private final SliderSetting jitterAmt    = new SliderSetting("Sapma Miktari (%)", 7f, 0f, 25f, 1f, () -> mode.is("Cancel") && randomize.get());
    private final BooleanSetting smartCancel = new BooleanSetting("Akilli Esik (Anti-Flag)", true, () -> mode.is("Cancel"));

    // --- Auto Jump Reset Ayarlari (Sadece Yerdeyken) ---
    private final SliderSetting jumpChance   = new SliderSetting("Ziplama Sansi (%)", 85f, 10f, 100f, 5f, () -> mode.is("AutoJumpReset"));
    private final SliderSetting minDelayMs   = new SliderSetting("Min Tepki (ms)", 25f, 0f, 150f, 5f, () -> mode.is("AutoJumpReset"));
    private final SliderSetting maxDelayMs   = new SliderSetting("Max Tepki (ms)", 85f, 25f, 220f, 5f, () -> mode.is("AutoJumpReset"));
    private final SliderSetting jumpCooldown = new SliderSetting("Ziplama Bekleme (ms)", 280f, 100f, 900f, 20f, () -> mode.is("AutoJumpReset"));
    private final BooleanSetting onlyMoving  = new BooleanSetting("Sadece Hareket Halinde", true, () -> mode.is("AutoJumpReset"));
    private final BooleanSetting stopSprint  = new BooleanSetting("Ziplarken Sprint Kes", true, () -> mode.is("AutoJumpReset"));

    // --- Durum Filtreleri ---
    private final BooleanSetting pauseOnGlide  = new BooleanSetting("Elytra'da Pasif", true);
    private final BooleanSetting pauseInLiquid = new BooleanSetting("Sivida Pasif", true);

    private final TimerUtil cooldownTimer = new TimerUtil();
    private int lastHurtTime = 0;
    private long scheduledJumpAtMs = 0L;
    private boolean jumpQueued = false;

    public Velocity() {
        addSettings(
                mode,
                horizontal,
                vertical,
                randomize,
                jitterAmt,
                smartCancel,
                jumpChance,
                minDelayMs,
                maxDelayMs,
                jumpCooldown,
                onlyMoving,
                stopSprint,
                pauseOnGlide,
                pauseInLiquid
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
        if (mc.options != null) {
            mc.options.jumpKey.setPressed(false);
        }
        super.onDisable();
    }

    private void resetState() {
        lastHurtTime = 0;
        scheduledJumpAtMs = 0L;
        jumpQueued = false;
        cooldownTimer.reset();
    }

    @Override
    public void onEvent(Event event) {
        if (mc.player == null || mc.world == null) return;
        if (!(event instanceof EventUpdate)) return;

        int hurtTime = mc.player.hurtTime;

        if (hurtTime == 0) {
            jumpQueued = false;
            scheduledJumpAtMs = 0L;
        }

        if (isPaused()) {
            lastHurtTime = hurtTime;
            jumpQueued = false;
            scheduledJumpAtMs = 0L;
            return;
        }

        boolean newHit = hurtTime > 0 && hurtTime > lastHurtTime;

        if (mode.is("Cancel")) {
            if (newHit) {
                applyCancelBypass();
            }
        } else if (mode.is("AutoJumpReset")) {
            if (newHit && mc.player.isOnGround() && canQueueJumpReset()) {
                long minD = Math.min(minDelayMs.get().longValue(), maxDelayMs.get().longValue());
                long maxD = Math.max(minDelayMs.get().longValue(), maxDelayMs.get().longValue());
                long delay = maxD > minD ? ThreadLocalRandom.current().nextLong(minD, maxD + 1L) : minD;

                scheduledJumpAtMs = System.currentTimeMillis() + delay;
                jumpQueued = true;
            }

            if (jumpQueued && hurtTime > 0 && System.currentTimeMillis() >= scheduledJumpAtMs) {
                jumpQueued = false;
                scheduledJumpAtMs = 0L;
                if (mc.player.isOnGround() && !isPaused()) {
                    executeJumpReset();
                }
            }
        }

        lastHurtTime = hurtTime;
    }

    private boolean isPaused() {
        if (mc.player == null || mc.world == null) return true;
        if (mc.player.isDead() || mc.player.isSpectator() || mc.player.getAbilities().flying) return true;
        if (mc.player.isClimbing() || mc.player.hasVehicle() || isTouchingCobweb()) return true;
        if (pauseOnGlide.get() && mc.player.isGliding()) return true;
        if (pauseInLiquid.get() && (mc.player.isTouchingWater() || mc.player.isInLava() || mc.player.isInFluid())) return true;
        if (mc.player.hasStatusEffect(StatusEffects.LEVITATION) || mc.player.hasStatusEffect(StatusEffects.SLOW_FALLING)) {
            return true;
        }

        ElytraTarget ely = Manager.FUNCTION_MANAGER != null ? Manager.FUNCTION_MANAGER.elytraTarget : null;
        if (ely != null && ely.isState() && ely.isRocketBusy()) return true;
        
        return false;
    }

    private boolean isTouchingCobweb() {
        BlockPos min = BlockPos.ofFloored(mc.player.getBoundingBox().minX + 1.0E-4, mc.player.getBoundingBox().minY + 1.0E-4, mc.player.getBoundingBox().minZ + 1.0E-4);
        BlockPos max = BlockPos.ofFloored(mc.player.getBoundingBox().maxX - 1.0E-4, mc.player.getBoundingBox().maxY - 1.0E-4, mc.player.getBoundingBox().maxZ - 1.0E-4);
        for (BlockPos pos : BlockPos.iterate(min, max)) {
            if (mc.world.getBlockState(pos).isOf(Blocks.COBWEB)) {
                return true;
            }
        }
        return false;
    }

    private void applyCancelBypass() {
        double hScale = horizontal.get().doubleValue() / 100.0;
        double vScale = vertical.get().doubleValue() / 100.0;

        if (randomize.get() && jitterAmt.get().floatValue() > 0f) {
            double maxJitter = jitterAmt.get().doubleValue() / 100.0;
            double gauss = MathHelper.clamp(ThreadLocalRandom.current().nextGaussian() * 0.45, -1.0, 1.0);
            double delta = gauss * maxJitter;
            hScale = hScale + delta;
            vScale = vScale + (delta * 0.35);
        }

        if (smartCancel.get()) {
            hScale = MathHelper.clamp(hScale, 0.15, 1.0);
            vScale = MathHelper.clamp(vScale, 0.65, 1.0);
        } else {
            hScale = MathHelper.clamp(hScale, 0.0, 1.0);
            vScale = MathHelper.clamp(vScale, 0.0, 1.0);
        }

        Vec3d vel = mc.player.getVelocity();
        double nextX = vel.x * hScale;
        double nextY = (vScale < 0.999) ? vel.y * vScale : vel.y;
        double nextZ = vel.z * hScale;

        mc.player.setVelocity(nextX, nextY, nextZ);
    }

    private boolean canQueueJumpReset() {
        if (!cooldownTimer.hasTimeElapsed(jumpCooldown.get().longValue())) return false;
        if (onlyMoving.get() && !isPlayerMoving()) return false;

        double roll = ThreadLocalRandom.current().nextDouble(0.0, 100.0);
        return roll <= jumpChance.get().doubleValue();
    }

    private void executeJumpReset() {
        if (stopSprint.get() && mc.player.isSprinting()) {
            mc.player.setSprinting(false);
        }
        mc.player.jump();
        cooldownTimer.reset();
    }

    private boolean isPlayerMoving() {
        if (mc.player == null) return false;
        boolean inputMoving = mc.player.input.movementForward != 0f || mc.player.input.movementSideways != 0f;
        double horizSpeedSq = mc.player.getVelocity().horizontalLengthSquared();
        return inputMoving || horizSpeedSq > 1.0E-4;
    }
}
