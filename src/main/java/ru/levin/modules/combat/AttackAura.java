package ru.levin.modules.combat;

import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.passive.AnimalEntity;
import net.minecraft.entity.passive.VillagerEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.ClientCommandC2SPacket;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import ru.levin.events.Event;
import ru.levin.events.impl.EventUpdate;
import ru.levin.events.impl.input.EventKeyBoard;
import ru.levin.events.impl.move.EventMotion;
import ru.levin.events.impl.player.EventSprint;
import ru.levin.manager.Manager;
import ru.levin.mixin.iface.ClientPlayerEntityAccessor;
import ru.levin.modules.Function;
import ru.levin.modules.FunctionAnnotation;
import ru.levin.modules.Type;
import ru.levin.modules.combat.rotation.AimDrift;
import ru.levin.modules.movement.ElytraTarget;
import ru.levin.modules.render.littlePet.GhostWolfEntity;
import ru.levin.modules.setting.BindBooleanSetting;
import ru.levin.modules.setting.BooleanSetting;
import ru.levin.modules.setting.ModeSetting;
import ru.levin.modules.setting.MultiSetting;
import ru.levin.modules.setting.SliderSetting;
import ru.levin.util.math.RayTraceUtil;
import ru.levin.util.move.MoveUtil;
import ru.levin.util.player.AuraUtil;
import ru.levin.util.player.InventoryUtil;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

import static net.minecraft.util.Hand.MAIN_HAND;

@SuppressWarnings("All")
@FunctionAnnotation(name = "AttackAura", keywords = {"Пиздить", "Хуячить", "KillAura"}, desc = "Ебашит бошки всем вокруг", type = Type.Combat)
public class AttackAura extends Function {

    private final ModeSetting mode = new ModeSetting("Мод",
            "PolarAC",
            "PolarAC",
            "ReallyWorld",
            "HollyWorld",
            "FunTime",
            "FunTime snap",
            "SpookyTime",
            "Snap",
            "LegitSnap",
            "KoopinAc",
            "LonyGrief",
            "1.8.8",
            "MLSAC"
    );

    private final MultiSetting targets = new MultiSetting(
            "Цели",
            Arrays.asList("Игроки", "Голые", "Мобы", "Монстры"),
            new String[]{"Игроки", "Голые", "Друзья", "Мобы", "Монстры", "Жители"}
    );

    private final ModeSetting sort = new ModeSetting("Сортировать",
            "По здоровью",
            "По здоровью",
            "По дистанции",
            "По броне"
    );

    private final MultiSetting setting = new MultiSetting(
            "Настройки",
            Arrays.asList("Только критами", "Ломать щит", "Отжим щита"),
            new String[]{"Только критами", "Ломать щит", "Отжим щита"}
    );

    private final SliderSetting distance = new SliderSetting("Радиус атаки", 3.0f, 1.8f, 6f, 0.1f);
    private final SliderSetting rotateDistance = new SliderSetting("Радиус обнаружения", 6f, 0.0f, 10f, 0.1f);

    private final SliderSetting elytraDistance = new SliderSetting("Радиус на элитрах", 50f, 0f, 80f, 1f);
    private final BooleanSetting clientLook = new BooleanSetting("Client Look", false);
    private final SliderSetting axeSlotPref = new SliderSetting("Balta Slotu (0=Oto)", 0f, 0f, 9f, 1f);
    private final SliderSetting snapSpeed = new SliderSetting(
            "Скорость снапов",
            150,
            50,
            300,
            50f,
            () -> mode.is("Snap") || mode.is("FunTime snap") || mode.is("MLSAC")
    );

    private final BindBooleanSetting onlySpaceCritical = new BindBooleanSetting("Только с пробелом", false, () -> setting.get("Только критами"));
    private final BooleanSetting noAttackIfEat = new BooleanSetting("Не бить если ешь", false);
    private final BooleanSetting raycast = new BooleanSetting("Проверять наведение", false);

    public final BooleanSetting correction = new BooleanSetting("Коррекция", true);
    public final ModeSetting correctionType = new ModeSetting(() -> correction.get(), "Тип коррекции", "Free", "Free", "Focus");
    private final ModeSetting sprintreset = new ModeSetting("Тип спринта", "CritTap", "Rage", "Legit", "None", "CritTap");

    public LivingEntity target = null;
    private long cpsLimit = 0L;
    private long lastHitMs = 0L;
    private int preSprintTicks = 0;
    private boolean blockInput = false;
    private boolean lookActive = false;
    private float savedYaw, savedPitch, writtenYaw, writtenPitch;
    private boolean slowDown = false;
    private double lastTargetDist = 0.0;

    private LivingEntity trackedSideTarget = null;
    private int sideSign = 1;
    private float currentSideOffset = 1.40f;
    private boolean wasAttackWindow = false;
    private Vec3d currentHitboxPoint = null;

    private final AimDrift aimDrift = new AimDrift();
    private final Random random = new Random();

    public AttackAura() {
        addSettings(
                mode,
                targets,
                sort,
                setting,
                distance,
                rotateDistance,
                elytraDistance,
                snapSpeed,
                axeSlotPref,
                clientLook,
                correction,
                correctionType,
                sprintreset,
                onlySpaceCritical,
                noAttackIfEat,
                raycast
        );
    }
    @Override
    public void onEvent(Event event) {
        ClientPlayerEntity player = mc.player;
        if (player == null || player.isDead()) {
            target = null;
            preSprintTicks = 0;
            return;
        }

        if (event instanceof EventKeyBoard e) {
            boolean critWindow = sprintreset.is("None") && setting.get("Только критами")
                    && target != null && !mc.player.isOnGround()
                    && mc.player.getVelocity().y < -0.08
                    && mc.player.fallDistance > 0.0f
                    && shouldAttack(target);
            if (sprintreset.is("None") && (blockInput || critWindow)) {
                e.setMovementForward(0f);
                e.setMovementStrafe(0f);
                e.setSprint(false);
            } else if (sprintreset.is("None") && slowDown && e.getMovementForward() > 0) {
                e.setMovementForward(0.3f);
                e.setSprint(false);
            }

            if (sprintreset.is("CritTap") && setting.get("Только критами") && target != null
                    && !mc.player.isOnGround() && !mc.player.isTouchingWater() && !mc.player.isClimbing()
                    && mc.player.getVelocity().y < -0.05
                    && mc.player.fallDistance > 0.0f
                    && AuraUtil.getDistance(target) <= distance.get().doubleValue() + 0.4
                    && mc.player.getAttackCooldownProgress(0.5f) >= 0.85f) {
                if (mc.player.isSprinting()) {
                    mc.player.setSprinting(false);
                }
                e.setSprint(false);
            }

            LivingEntity focusTarget = (target != null && isValidTarget(target)) ? target : findTarget();
            if (correction.get() && focusTarget != null && correctionType.is("Focus")) {
                float yawToTarget = (float) Math.toDegrees(
                        Math.atan2(focusTarget.getZ() - mc.player.getZ(), focusTarget.getX() - mc.player.getX())
                ) - 90.0f;
                MoveUtil.fixFocusMovement(e, yawToTarget);
            } else if (correction.get() && correctionType.is("Free")) {
                float fixYaw = Manager.FUNCTION_MANAGER.autoPotion.isActivePotion
                        ? Manager.ROTATION.getPitch()
                        : Manager.ROTATION.getYaw();
                MoveUtil.fixMovement(e, fixYaw);
            }
        }

        if (event instanceof EventSprint sprint) {
            if (sprintreset.is("Legit")) {
                if (canAttack() && target != null && player.isSprinting()) {
                    sprint.setSprinting(false);
                }
            }
        }

        if (event instanceof EventUpdate) {
            restoreClientLook();
            blockInput = false;

            if (target == null || !isValidTarget(target)) {
                target = findTarget();
            }

            if (target == null) {
                trackedSideTarget = null;
                currentHitboxPoint = null;
                wasAttackWindow = false;
                slowDown = false;
                lastTargetDist = 0.0;
                Manager.ROTATION.set(player.getYaw(), player.getPitch());
                cpsLimit = System.currentTimeMillis();
                return;
            }

            if (sprintreset.is("None") && setting.get("Только критами")) {
                double currentDist = AuraUtil.getDistance(target);
                boolean notFleeing = currentDist <= lastTargetDist + 0.05;
                net.minecraft.entity.effect.StatusEffectInstance speedEffect =
                        mc.player.getStatusEffect(StatusEffects.SPEED);
                boolean hasSpeedII = speedEffect != null && speedEffect.getAmplifier() >= 1;
                slowDown = currentDist <= 5.0 && notFleeing && hasSpeedII;
                lastTargetDist = currentDist;
            } else {
                slowDown = false;
            }

            handleAttackAndRotation(target);
            applyClientLook();
        }

        if (event instanceof EventMotion motion) {
            motion.setYaw(Manager.ROTATION.getYaw());
            motion.setPitch(Manager.ROTATION.getPitch());
        }
    }

    @Override
    protected void onEnable() {
        super.onEnable();
    }

    @Override
    protected void onDisable() {
        restoreClientLook();
        if (target != null && isValidTarget(target)) {
            Manager.ROTATION.smoothReturn(350);
        }

        target = null;
        trackedSideTarget = null;
        currentHitboxPoint = null;
        wasAttackWindow = false;
        cpsLimit = System.currentTimeMillis();
        super.onDisable();
    }

    private boolean isValidTarget(LivingEntity entity) {
        if (entity == null || entity.isDead() || !entity.isAlive() || entity == mc.player) return false;

        double dist = AuraUtil.getDistance(entity);
        double attackRange = distance.get().doubleValue();
        double detectRange = mc.player.isGliding() ? elytraDistance.get().doubleValue() : rotateDistance.get().doubleValue();

        if (dist > attackRange && (detectRange <= 0 || dist > detectRange)) return false;
        if (Manager.FUNCTION_MANAGER.antiBot.check(entity)) return false;

        if (entity instanceof PlayerEntity) {
            if (!targets.get("Игроки")) return false;
            if (!targets.get("Друзья") && Manager.FRIEND_MANAGER.isFriend(entity.getName().getString())) return false;
        } else if (entity instanceof VillagerEntity && !targets.get("Жители")) return false;
        else if (entity instanceof MobEntity || entity instanceof AnimalEntity) {
            if (!targets.get("Мобы")) return false;
        } else if (entity instanceof Monster && !targets.get("Монстры")) return false;

        if (entity instanceof ArmorStandEntity) return false;
        if (Manager.FUNCTION_MANAGER.littleSnickers.state && (entity instanceof GhostWolfEntity)) return false;

        return true;
    }

    private LivingEntity findTarget() {
        List<LivingEntity> list = new ArrayList<>();
        for (Entity e : Manager.SYNC_MANAGER.getEntities()) {
            if (e instanceof LivingEntity le && isValidTarget(le)) list.add(le);
        }
        if (list.isEmpty()) return null;

        switch (sort.get()) {
            case "По здоровью":
                list.sort(Comparator.comparing(LivingEntity::getHealth));
                break;
            case "По дистанции":
                list.sort(Comparator.comparingDouble(mc.player::distanceTo));
                break;
            case "По броне":
                list.sort(Comparator.comparingDouble(AuraUtil::getArmor));
                break;
            default:
                break;
        }
        return list.get(0);
    }

    private float nextSideOffset() {
        return 1.35f + random.nextFloat() * 0.10f;
    }

    private Vec3d pickHitboxPoint(LivingEntity entity) {
        Box box = entity.getBoundingBox();
        double minX = MathHelper.lerp(0.20, box.minX, box.maxX);
        double maxX = MathHelper.lerp(0.80, box.minX, box.maxX);
        double minY = MathHelper.lerp(0.25, box.minY, box.maxY);
        double maxY = MathHelper.lerp(0.80, box.minY, box.maxY);
        double minZ = MathHelper.lerp(0.20, box.minZ, box.maxZ);
        double maxZ = MathHelper.lerp(0.80, box.minZ, box.maxZ);

        double px = MathHelper.lerp(random.nextDouble(), minX, maxX);
        double py = MathHelper.lerp(random.nextDouble(), minY, maxY);
        double pz = MathHelper.lerp(random.nextDouble(), minZ, maxZ);
        return new Vec3d(px, py, pz);
    }

    private Vec3d clampInsideHitbox(LivingEntity entity, Vec3d point) {
        Box box = entity.getBoundingBox();
        double padX = Math.min(0.03, (box.maxX - box.minX) * 0.1);
        double padY = Math.min(0.03, (box.maxY - box.minY) * 0.05);
        double padZ = Math.min(0.03, (box.maxZ - box.minZ) * 0.1);
        return new Vec3d(
                MathHelper.clamp(point.x, box.minX + padX, box.maxX - padX),
                MathHelper.clamp(point.y, box.minY + padY, box.maxY - padY),
                MathHelper.clamp(point.z, box.minZ + padZ, box.maxZ - padZ)
        );
    }

    private void handleAttackAndRotation(LivingEntity t) {
        float currYaw = Manager.ROTATION.getYaw();
        float currPitch = Manager.ROTATION.getPitch();

        boolean canAttackNow = shouldAttack(t);
        boolean noPotion = !Manager.FUNCTION_MANAGER.autoPotion.isActivePotion;

        if (handleElytraRotation(t)) {
            ElytraTarget ely = Manager.FUNCTION_MANAGER.elytraTarget;
            boolean elytraOk = (ely == null || !ely.state) || ely.allowPredictHit(t, distance.get().doubleValue());
            boolean rayOkElytra = !raycast.get() || RayTraceUtil.getMouseOver(t, currYaw, currPitch, distance.get().floatValue()) == t;
            if (canAttackNow && rayOkElytra && noPotion && elytraOk) {
                attackTarget(mc.player);
                lastHitMs = System.currentTimeMillis();
            }
            return;
        }

        if (mode.is("MLSAC")) {
            handleMlsacRotation(t, currYaw, currPitch, canAttackNow, noPotion);
            return;
        }

        if (mode.is("Snap")) {
            handleSnapRotation(t, currYaw, currPitch, canAttackNow, noPotion);
            return;
        }

        if (mode.is("FunTime snap")) {
            handleFunTimeSnapRotation(t, currYaw, currPitch, canAttackNow, noPotion);
            return;
        }

        aimDrift.setTarget(t);

        long now = System.currentTimeMillis();
        long postHitWindowMs = Math.max(80L, (long) snapSpeed.get().floatValue());
        boolean inPostHitLeftWindow = (now - lastHitMs) < postHitWindowMs;
        boolean readyToHit = canAttackNow && canAttack() && noPotion;

        double dxToTarget = t.getX() - mc.player.getX();
        double dzToTarget = t.getZ() - mc.player.getZ();
        double horizLen = Math.max(0.0001, Math.hypot(dxToTarget, dzToTarget));
        double dirX = dxToTarget / horizLen;
        double dirZ = dzToTarget / horizLen;

        double rightX = -dirZ;
        double rightZ = dirX;
        float sideOffsetBlocks = 0.10f;

        Vec3d eyePos = mc.player.getEyePos();
        Vec3d aimPoint;

        boolean wantTargetSnap = readyToHit && !inPostHitLeftWindow;

        if (wantTargetSnap) {
            aimPoint = aimDrift.getDriftPosition(t, true);
        } else if (inPostHitLeftWindow) {
            Vec3d basePos = aimDrift.getDriftPosition(t, false);
            aimPoint = new Vec3d(basePos.x - rightX * sideOffsetBlocks, basePos.y, basePos.z - rightZ * sideOffsetBlocks);
        } else {
            Vec3d basePos = aimDrift.getDriftPosition(t, false);
            aimPoint = new Vec3d(basePos.x + rightX * sideOffsetBlocks, basePos.y, basePos.z + rightZ * sideOffsetBlocks);
        }

        double aimDx = aimPoint.x - eyePos.x;
        double aimDy = aimPoint.y - eyePos.y;
        double aimDz = aimPoint.z - eyePos.z;
        double aimHDist = Math.max(0.05, Math.hypot(aimDx, aimDz));

        float targetYaw = (float) Math.toDegrees(Math.atan2(aimDz, aimDx)) - 90.0f;
        float targetPitch = MathHelper.clamp((float) -Math.toDegrees(Math.atan2(aimDy, aimHDist)), -89.9f, 89.9f);

        float maxPitchClamp = correction.get() && correctionType.is("Focus") ? 36.0f : 46.0f;
        targetPitch = MathHelper.clamp(targetPitch, -maxPitchClamp, maxPitchClamp);

        float yawDiff = Math.abs(MathHelper.wrapDegrees(targetYaw - currYaw));
        float pitchDiff = Math.abs(targetPitch - currPitch);

        float yawSpeed = wantTargetSnap
                ? MathHelper.clamp(yawDiff * 0.65f + 14.0f, 18.0f, 60.0f)
                : MathHelper.clamp(yawDiff * 0.35f + 6.0f, 8.0f, 32.0f);
        float pitchSpeed = wantTargetSnap
                ? MathHelper.clamp(pitchDiff * 0.42f + 2.5f, 3.5f, 16.0f)
                : MathHelper.clamp(pitchDiff * 0.25f + 1.5f, 2.0f, 8.0f);

        Manager.ROTATION.setSmooth(targetYaw, targetPitch, 1.0f, yawSpeed, pitchSpeed, true);

        float updatedYaw = Manager.ROTATION.getYaw();
        float updatedPitch = Manager.ROTATION.getPitch();

        boolean rayHitTarget = !raycast.get()
                || RayTraceUtil.getMouseOver(t, updatedYaw, updatedPitch, distance.get().floatValue()) == t;

        if (readyToHit && rayHitTarget) {
            attackTarget(mc.player);
            lastHitMs = System.currentTimeMillis();
        }
    }

        private void handleMlsacRotation(LivingEntity t, float currYaw, float currPitch, boolean canAttackNow, boolean noPotion) {
        if (trackedSideTarget != t) {
            trackedSideTarget = t;
            sideSign = random.nextBoolean() ? 1 : -1;
            currentSideOffset = 0.03f + random.nextFloat() * 0.05f;
            wasAttackWindow = false;
            currentHitboxPoint = pickHitboxPoint(t);
        }

        aimDrift.setTarget(t);

        boolean readyToHit = canAttackNow && canAttack() && noPotion;

        if (readyToHit && !wasAttackWindow) {
            currentHitboxPoint = pickHitboxPoint(t);
        } else if (!readyToHit && random.nextFloat() < 0.05f) {
            if (random.nextFloat() < 0.35f) {
                sideSign = -sideSign;
            }
            currentSideOffset = 0.03f + random.nextFloat() * 0.05f;
        }
        wasAttackWindow = readyToHit;

        double dxToTarget = t.getX() - mc.player.getX();
        double dzToTarget = t.getZ() - mc.player.getZ();
        double horizLen = Math.max(0.0001, Math.hypot(dxToTarget, dzToTarget));
        double dirX = dxToTarget / horizLen;
        double dirZ = dzToTarget / horizLen;
        double rightX = -dirZ;
        double rightZ = dirX;

        Vec3d eyePos = mc.player.getEyePos();
        Vec3d aimPoint;

        double timeSec = System.currentTimeMillis() / 1000.0;
        double humanWaveX = Math.sin(timeSec * 3.1) * 0.015 + (random.nextDouble() - 0.5) * 0.018;
        double humanWaveY = Math.cos(timeSec * 2.4) * 0.012 + (random.nextDouble() - 0.5) * 0.014;
        double humanWaveZ = Math.sin(timeSec * 2.8 + 1.1) * 0.015 + (random.nextDouble() - 0.5) * 0.018;

        if (readyToHit) {
            Box box = t.getBoundingBox();
            Vec3d basePt = currentHitboxPoint != null ? currentHitboxPoint : box.getCenter();
            Vec3d shiftedPt = new Vec3d(
                    basePt.x + (t.getX() - t.prevX) + humanWaveX,
                    basePt.y + (t.getY() - t.prevY) + humanWaveY,
                    basePt.z + (t.getZ() - t.prevZ) + humanWaveZ
            );
            currentHitboxPoint = clampInsideHitbox(t, shiftedPt);
            aimPoint = currentHitboxPoint;
        } else {
            Vec3d basePos = aimDrift.getDriftPosition(t, false);
            aimPoint = new Vec3d(
                    basePos.x + rightX * sideSign * currentSideOffset + humanWaveX,
                    basePos.y + humanWaveY,
                    basePos.z + rightZ * sideSign * currentSideOffset + humanWaveZ
            );
        }

        double aimDx = aimPoint.x - eyePos.x;
        double aimDy = aimPoint.y - eyePos.y;
        double aimDz = aimPoint.z - eyePos.z;
        double aimHDist = Math.max(0.05, Math.hypot(aimDx, aimDz));

        float targetYaw = (float) Math.toDegrees(Math.atan2(aimDz, aimDx)) - 90.0f;
        float rawTargetPitch = MathHelper.clamp((float) -Math.toDegrees(Math.atan2(aimDy, aimHDist)), -89.9f, 89.9f);

        boolean targetAbove = rawTargetPitch < -3.0f || aimDy > 0.35;
        boolean verticalEngagement = !mc.player.isOnGround() || !t.isOnGround() || Math.abs(aimDy) > 0.55 || targetAbove;

        float baseMaxPitch = correction.get() && correctionType.is("Focus") ? 36.0f : 46.0f;
        float maxPitchClamp = verticalEngagement ? 65.0f : Math.min(baseMaxPitch, 11.0f);
        float targetPitch = MathHelper.clamp(rawTargetPitch, -maxPitchClamp, maxPitchClamp);

        float yawDiff = Math.abs(MathHelper.wrapDegrees(targetYaw - currYaw));
        float pitchDiff = Math.abs(targetPitch - currPitch);

        float naturalModulation = 0.85f + 0.15f * (float) Math.sin(timeSec * 4.2) + random.nextFloat() * 0.12f;

        float baseYawSpeed = readyToHit
                ? MathHelper.clamp(yawDiff * 0.28f + 5.5f, 8.0f, 42.0f)
                : MathHelper.clamp(yawDiff * 0.16f + 3.0f, 4.5f, 18.0f);
        float yawSpeed = baseYawSpeed * naturalModulation;

        float minPitchSpeed = verticalEngagement ? 1.8f : 0.6f;
        float maxPitchSpeed = verticalEngagement ? (readyToHit ? 9.5f : 5.0f) : (readyToHit ? 3.0f : 1.5f);
        float pitchFactor = verticalEngagement ? 0.14f : 0.06f;
        float pitchSpeed = MathHelper.clamp(pitchDiff * pitchFactor + minPitchSpeed, minPitchSpeed, maxPitchSpeed)
                * (0.88f + random.nextFloat() * 0.18f);

        Manager.ROTATION.setSmooth(targetYaw, targetPitch, 1.0f, yawSpeed, pitchSpeed, true);

        float updatedYaw = Manager.ROTATION.getYaw();
        float updatedPitch = Manager.ROTATION.getPitch();

        float remainingYaw = Math.abs(MathHelper.wrapDegrees(targetYaw - updatedYaw));
        boolean yawAlignedForHit = !readyToHit || remainingYaw <= 8.5f;
        boolean rayHitTarget = !raycast.get()
                || RayTraceUtil.getMouseOver(t, updatedYaw, updatedPitch, distance.get().floatValue()) == t;

        if (readyToHit && yawAlignedForHit && rayHitTarget) {
            attackTarget(mc.player);
            lastHitMs = System.currentTimeMillis();
        }
    }

    private void handleSnapRotation(LivingEntity t, float currYaw, float currPitch, boolean canAttackNow, boolean noPotion) {
        if (trackedSideTarget != t) {
            trackedSideTarget = t;
            sideSign = random.nextBoolean() ? 1 : -1;
            currentSideOffset = 1.85f + random.nextFloat() * 0.30f;
            wasAttackWindow = false;
            currentHitboxPoint = pickHitboxPoint(t);
        }

        aimDrift.setTarget(t);

        long now = System.currentTimeMillis();
        long focusWindowMs = Math.max(75L, (long) (snapSpeed.get().floatValue() * 0.55f));
        boolean recentlyAttacked = (now - lastHitMs) < focusWindowMs;
        boolean readyToHit = canAttackNow && canAttack() && noPotion;
        boolean focusOnTarget = readyToHit && !recentlyAttacked;

        if (focusOnTarget && !wasAttackWindow) {
            currentHitboxPoint = pickHitboxPoint(t);
        } else if (!focusOnTarget && wasAttackWindow) {
            if (random.nextFloat() < 0.60f) {
                sideSign = -sideSign;
            }
            currentSideOffset = 1.85f + random.nextFloat() * 0.30f;
        }
        wasAttackWindow = focusOnTarget;

        double dxToTarget = t.getX() - mc.player.getX();
        double dzToTarget = t.getZ() - mc.player.getZ();
        double horizLen = Math.max(0.0001, Math.hypot(dxToTarget, dzToTarget));
        double dirX = dxToTarget / horizLen;
        double dirZ = dzToTarget / horizLen;
        double rightX = -dirZ;
        double rightZ = dirX;

        Vec3d eyePos = mc.player.getEyePos();
        Vec3d aimPoint;

        if (focusOnTarget) {
            Box box = t.getBoundingBox();
            Vec3d basePt = currentHitboxPoint != null ? currentHitboxPoint : box.getCenter();
            Vec3d shiftedPt = new Vec3d(
                    basePt.x + (t.getX() - t.prevX),
                    basePt.y + (t.getY() - t.prevY),
                    basePt.z + (t.getZ() - t.prevZ)
            );
            currentHitboxPoint = clampInsideHitbox(t, shiftedPt);
            aimPoint = currentHitboxPoint;
        } else {
            Vec3d basePos = aimDrift.getDriftPosition(t, false);
            double microJitter = (random.nextDouble() - 0.5) * 0.06;
            aimPoint = new Vec3d(
                    basePos.x + rightX * sideSign * currentSideOffset + microJitter,
                    basePos.y + (random.nextDouble() - 0.5) * 0.05,
                    basePos.z + rightZ * sideSign * currentSideOffset - microJitter
            );
        }

        double aimDx = aimPoint.x - eyePos.x;
        double aimDy = aimPoint.y - eyePos.y;
        double aimDz = aimPoint.z - eyePos.z;
        double aimHDist = Math.max(0.05, Math.hypot(aimDx, aimDz));

        float targetYaw = (float) Math.toDegrees(Math.atan2(aimDz, aimDx)) - 90.0f;
        float rawTargetPitch = MathHelper.clamp((float) -Math.toDegrees(Math.atan2(aimDy, aimHDist)), -89.9f, 89.9f);

        boolean targetAbove = rawTargetPitch < -3.0f || aimDy > 0.35;
        boolean verticalEngagement = !mc.player.isOnGround() || !t.isOnGround() || Math.abs(aimDy) > 0.55 || targetAbove;

        float baseMaxPitch = correction.get() && correctionType.is("Focus") ? 36.0f : 46.0f;
        float maxPitchClamp = verticalEngagement ? 70.0f : Math.min(baseMaxPitch, 16.0f);
        float targetPitch = MathHelper.clamp(rawTargetPitch, -maxPitchClamp, maxPitchClamp);

        float yawDiff = Math.abs(MathHelper.wrapDegrees(targetYaw - currYaw));
        float pitchDiff = Math.abs(targetPitch - currPitch);

        float yawSpeed = focusOnTarget
                ? MathHelper.clamp(yawDiff * 0.95f + 24.0f, 45.0f, 140.0f)
                : MathHelper.clamp(yawDiff * 0.38f + 9.0f, 12.0f, 42.0f);

        float minPitchSpeed = verticalEngagement ? 3.5f : 1.5f;
        float maxPitchSpeed = verticalEngagement ? (focusOnTarget ? 20.0f : 10.0f) : (focusOnTarget ? 6.0f : 3.2f);
        float pitchFactor = verticalEngagement ? 0.28f : 0.12f;
        float pitchSpeed = MathHelper.clamp(pitchDiff * pitchFactor + minPitchSpeed, minPitchSpeed, maxPitchSpeed);

        Manager.ROTATION.setSmooth(targetYaw, targetPitch, 1.0f, yawSpeed, pitchSpeed, true);

        float updatedYaw = Manager.ROTATION.getYaw();
        float updatedPitch = Manager.ROTATION.getPitch();

        float remainingYaw = Math.abs(MathHelper.wrapDegrees(targetYaw - updatedYaw));
        boolean yawAlignedForHit = !focusOnTarget || remainingYaw <= 10.0f;
        boolean rayHitTarget = !raycast.get()
                || RayTraceUtil.getMouseOver(t, updatedYaw, updatedPitch, distance.get().floatValue()) == t;

        if (readyToHit && yawAlignedForHit && rayHitTarget) {
            attackTarget(mc.player);
            lastHitMs = System.currentTimeMillis();
        }
    }

    private void handleFunTimeSnapRotation(LivingEntity t, float currYaw, float currPitch, boolean canAttackNow, boolean noPotion) {
        if (trackedSideTarget != t) {
            trackedSideTarget = t;
            sideSign = random.nextBoolean() ? 1 : -1;
            currentSideOffset = nextSideOffset();
            wasAttackWindow = false;
            currentHitboxPoint = pickHitboxPoint(t);
        }

        aimDrift.setTarget(t);

        long now = System.currentTimeMillis();
        long postHitWindowMs = Math.max(85L, (long) (snapSpeed.get().floatValue() * 0.65f));
        boolean inPostHitCooldown = (now - lastHitMs) < postHitWindowMs;
        boolean readyToHit = canAttackNow && canAttack() && noPotion;
        boolean wantTargetSnap = readyToHit && !inPostHitCooldown;

        if (wantTargetSnap && !wasAttackWindow) {
            currentHitboxPoint = pickHitboxPoint(t);
        } else if (!wantTargetSnap && wasAttackWindow) {
            sideSign = -sideSign;
            currentSideOffset = nextSideOffset();
        }
        wasAttackWindow = wantTargetSnap;

        double dxToTarget = t.getX() - mc.player.getX();
        double dzToTarget = t.getZ() - mc.player.getZ();
        double horizLen = Math.max(0.0001, Math.hypot(dxToTarget, dzToTarget));
        double dirX = dxToTarget / horizLen;
        double dirZ = dzToTarget / horizLen;

        double rightX = -dirZ;
        double rightZ = dirX;

        Vec3d eyePos = mc.player.getEyePos();
        Vec3d aimPoint;

        if (wantTargetSnap) {
            Box box = t.getBoundingBox();
            Vec3d basePt = currentHitboxPoint != null ? currentHitboxPoint : box.getCenter();
            Vec3d shiftedPt = new Vec3d(
                    basePt.x + (t.getX() - t.prevX),
                    basePt.y + (t.getY() - t.prevY),
                    basePt.z + (t.getZ() - t.prevZ)
            );
            currentHitboxPoint = clampInsideHitbox(t, shiftedPt);
            aimPoint = currentHitboxPoint;
        } else {
            Vec3d basePos = aimDrift.getDriftPosition(t, false);
            aimPoint = new Vec3d(
                    basePos.x + rightX * sideSign * currentSideOffset,
                    basePos.y,
                    basePos.z + rightZ * sideSign * currentSideOffset
            );
        }

        double aimDx = aimPoint.x - eyePos.x;
        double aimDy = aimPoint.y - eyePos.y;
        double aimDz = aimPoint.z - eyePos.z;
        double aimHDist = Math.max(0.05, Math.hypot(aimDx, aimDz));

        float targetYaw = (float) Math.toDegrees(Math.atan2(aimDz, aimDx)) - 90.0f;
        float rawTargetPitch = MathHelper.clamp((float) -Math.toDegrees(Math.atan2(aimDy, aimHDist)), -89.9f, 89.9f);

        // Rakip yukarıdaysa veya yükseklik farkı belirginse dikey açıyı serbest bırak; düz vs'de düşük tut
        boolean targetAbove = rawTargetPitch < -3.0f || aimDy > 0.35;
        boolean verticalEngagement = !mc.player.isOnGround() || !t.isOnGround() || Math.abs(aimDy) > 0.55 || targetAbove;

        float baseMaxPitch = correction.get() && correctionType.is("Focus") ? 36.0f : 46.0f;
        float maxPitchClamp = verticalEngagement ? 72.0f : Math.min(baseMaxPitch, 14.0f);
        float targetPitch = MathHelper.clamp(rawTargetPitch, -maxPitchClamp, maxPitchClamp);

        float yawDiff = Math.abs(MathHelper.wrapDegrees(targetYaw - currYaw));
        float pitchDiff = Math.abs(targetPitch - currPitch);

        float yawSpeed = wantTargetSnap
                ? MathHelper.clamp(yawDiff * 1.15f + 35.0f, 65.0f, 180.0f)
                : MathHelper.clamp(yawDiff * 0.35f + 8.0f, 12.0f, 36.0f);

        // Düz vs'de pitch hızını düşük tut, rakip yukarıdaysa veya snap anındaysa kademeli artır
        float minPitchSpeed = verticalEngagement ? 4.5f : 1.5f;
        float maxPitchSpeed = verticalEngagement ? (wantTargetSnap ? 24.0f : 12.0f) : (wantTargetSnap ? 6.5f : 3.2f);
        float pitchFactor = verticalEngagement ? 0.32f : 0.12f;
        float pitchSpeed = MathHelper.clamp(pitchDiff * pitchFactor + minPitchSpeed, minPitchSpeed, maxPitchSpeed);

        Manager.ROTATION.setSmooth(targetYaw, targetPitch, 1.0f, yawSpeed, pitchSpeed, true);

        float updatedYaw = Manager.ROTATION.getYaw();
        float updatedPitch = Manager.ROTATION.getPitch();

        float remainingYaw = Math.abs(MathHelper.wrapDegrees(targetYaw - updatedYaw));
        boolean yawAlignedForHit = !wantTargetSnap || remainingYaw <= 14.0f;
        boolean rayHitTarget = !raycast.get()
                || RayTraceUtil.getMouseOver(t, updatedYaw, updatedPitch, distance.get().floatValue()) == t;

        if (readyToHit && yawAlignedForHit && rayHitTarget) {
            attackTarget(mc.player);
            lastHitMs = System.currentTimeMillis();
        }
    }

    private void applyClientLook() {
        if (!clientLook.get() || mc.player == null) return;
        savedYaw = mc.player.getYaw();
        savedPitch = mc.player.getPitch();
        writtenYaw = Manager.ROTATION.getYaw();
        writtenPitch = Manager.ROTATION.getPitch();
        mc.player.setYaw(writtenYaw);
        mc.player.setPitch(writtenPitch);
        lookActive = true;
    }

    private void restoreClientLook() {
        if (!lookActive || mc.player == null) return;
        savedYaw += MathHelper.wrapDegrees(mc.player.getYaw() - writtenYaw);
        savedPitch = MathHelper.clamp(savedPitch + (mc.player.getPitch() - writtenPitch), -90f, 90f);
        mc.player.setYaw(savedYaw);
        mc.player.setPitch(savedPitch);
        lookActive = false;
    }

    private boolean handleElytraRotation(LivingEntity t) {
        ElytraTarget ely = Manager.FUNCTION_MANAGER.elytraTarget;
        return ely != null && ely.state && mc.player.isGliding();
    }

    public void attackTarget(PlayerEntity player) {
        boolean sprintStop = false;
        boolean canStartSprint = mc.player.input.movementForward > 0
                && !mc.player.hasStatusEffect(StatusEffects.BLINDNESS)
                && !mc.player.isGliding()
                && !mc.player.isUsingItem()
                && !mc.player.horizontalCollision
                && mc.player.getHungerManager().getFoodLevel() > 6
                && !mc.player.isSneaking();

        if (setting.get("Отжим щита") && mc.player.isBlocking()) {
            mc.interactionManager.stopUsingItem(mc.player);
        }

        if (sprintreset.is("None") && setting.get("Только критами")) {
            blockInput = true;
        }

        if (sprintreset.is("Legit")) {
            if (mc.player.isSprinting()) {
                mc.player.setSprinting(false);
            }
        }

        if (sprintreset.is("Rage")) {
            if (((ClientPlayerEntityAccessor) mc.player).getLastSprinting()) {
                mc.player.networkHandler.sendPacket(new ClientCommandC2SPacket(mc.player, ClientCommandC2SPacket.Mode.STOP_SPRINTING));
                mc.player.setSprinting(false);
                sprintStop = true;
            }
        }

        cpsLimit = System.currentTimeMillis() + 500L;

        if (setting.get("Ломать щит") && target instanceof PlayerEntity pe && shouldBreakShield(pe)) {
            if (shieldBreaker(pe)) {
                return;
            }
        }

        mc.interactionManager.attackEntity(player, target);
        mc.player.swingHand(MAIN_HAND);

        ElytraTarget elytraTarget = Manager.FUNCTION_MANAGER.elytraTarget;
        if (elytraTarget != null && elytraTarget.state) {
            elytraTarget.notifyAttackPerformed();
        }

        if (sprintreset.is("Rage") && sprintStop && canStartSprint) {
            if (((ClientPlayerEntityAccessor) mc.player).getLastSprinting()) {
                mc.player.networkHandler.sendPacket(new ClientCommandC2SPacket(mc.player, ClientCommandC2SPacket.Mode.START_SPRINTING));
                mc.player.setSprinting(true);
            }
        }
    }

    private boolean shouldAttack(LivingEntity e) {
        if (e == null || cpsLimit > System.currentTimeMillis()) return false;
        if (AuraUtil.getDistance(e) > distance.get().doubleValue()) return false;
        return canAttack();
    }

    private boolean canAttack() {
        if (mc.player.isUsingItem() && !mc.player.getActiveItem().isOf(Items.SHIELD)) return false;
        if (mc.player.isBlocking() && !setting.get("Отжим щита")) return false;

        if (System.currentTimeMillis() < cpsLimit
                || (!(mc.player.getMainHandStack().isOf(Items.MACE))
                && mc.player.getAttackCooldownProgress(mc.getRenderTickCounter().getTickDelta(true)) < 0.9F)) return false;

        boolean restrict = mc.player.hasStatusEffect(StatusEffects.BLINDNESS)
                || mc.player.hasStatusEffect(StatusEffects.LEVITATION)
                || mc.player.hasStatusEffect(StatusEffects.SLOW_FALLING)
                || mc.player.isInLava()
                || mc.player.inPowderSnow
                || mc.player.isClimbing()
                || mc.player.hasVehicle()
                || mc.player.getAbilities().flying
                || (mc.player.isInFluid() && !mc.options.jumpKey.isPressed())
                || MoveUtil.isInWeb();

        boolean fallingCrit = !mc.player.isOnGround() && mc.player.fallDistance > 0.0f;
        boolean needSpace = onlySpaceCritical.get()
                && mc.player.isOnGround()
                && mc.options.jumpKey.isPressed();

        if (setting.get("Только критами") && !restrict) {
            if (fallingCrit || needSpace) {
                if (sprintreset.is("CritTap") && mc.player.isSprinting()) {
                    mc.player.setSprinting(false);
                }
                return true;
            }
            return false;
        }
        return true;
    }

    private boolean shouldBreakShield(PlayerEntity player) {
        if (player == null || !player.isAlive()) return false;
        boolean holdingShield = player.getOffHandStack().isOf(Items.SHIELD)
                || player.getMainHandStack().isOf(Items.SHIELD);
        return holdingShield && (player.isUsingItem() || player.isBlocking());
    }

    private boolean shieldBreaker(PlayerEntity player) {
        if (mc.player == null || mc.interactionManager == null || mc.getNetworkHandler() == null) return false;
        if (!shouldBreakShield(player)) return false;

        int axeSlot = InventoryUtil.getAxe().slot();
        int pref = axeSlotPref.get().intValue();
        if (pref > 0 && mc.player.getInventory().getStack(pref - 1).getItem() instanceof net.minecraft.item.AxeItem) {
            axeSlot = pref - 1;
        }
        if (axeSlot == -1) return false;

        int originalSlot = mc.player.getInventory().selectedSlot;
        LivingEntity attackEntityTarget = (target != null && target.isAlive()) ? target : player;

        if (axeSlot < 9) {
            if (axeSlot != originalSlot) {
                mc.getNetworkHandler().sendPacket(new UpdateSelectedSlotC2SPacket(axeSlot));
                mc.interactionManager.attackEntity(mc.player, attackEntityTarget);
                mc.player.swingHand(Hand.MAIN_HAND);
                mc.getNetworkHandler().sendPacket(new UpdateSelectedSlotC2SPacket(originalSlot));
                mc.player.resetLastAttackedTicks();
            } else {
                mc.interactionManager.attackEntity(mc.player, attackEntityTarget);
                mc.player.swingHand(Hand.MAIN_HAND);
            }
            return true;
        }

        int syncId = mc.player.currentScreenHandler.syncId;
        int containerSlot = axeSlot;
        mc.interactionManager.clickSlot(syncId, containerSlot, originalSlot, SlotActionType.SWAP, mc.player);
        mc.interactionManager.attackEntity(mc.player, attackEntityTarget);
        mc.player.swingHand(Hand.MAIN_HAND);
        mc.interactionManager.clickSlot(syncId, containerSlot, originalSlot, SlotActionType.SWAP, mc.player);
        mc.player.resetLastAttackedTicks();
        return true;
    }

    private Vec3d predictPos(LivingEntity e) {
        Vec3d p = e.getPos();
        var ts = Manager.FUNCTION_MANAGER.targetStrafe;
        if (ts.state && ts.predictCheck.get()) {
            float pr = ts.predict.get().floatValue();
            if (pr > 0) {
                Vec3d v = e.getVelocity();
                p = p.add(v.x * pr, v.y * pr, v.z * pr);
            }
        }
        return p;
    }
}
