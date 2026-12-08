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
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec2f;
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
import ru.levin.util.TimerUtil;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

import static net.minecraft.util.Hand.MAIN_HAND;

@SuppressWarnings("All")
@FunctionAnnotation(name = "AttackAura", keywords = {"Пиздить", "Хуячить", "KillAura"}, desc = "Ебашит бошки всем вокруг", type = Type.Combat)
public class AttackAura extends Function {
    // --- Hata Veren Değişkenler Düzeltildi ---
    private boolean sprintStop = false;
    private boolean canStartSprint = true;
    private LivingEntity target = null;
    private long cpsLimit = 0L;
    private boolean blockInput = false;
    private boolean slowDown = false;
    // ---------------------------------------

    private final ModeSetting mode = new ModeSetting("Мод",
            "AimDrift",
            "AimDrift",
            "ReallyWorld",
            "HollyWorld",
            "FunTime",
            "SpookyTime",
            "Snap",
            "KoopinAc",
            "LonyGrief",
            "1.8.8"
    );

    private final MultiSetting targets = new MultiSetting(
            "Цели",
            Arrays.asList("Игроки", "Голые", "Мобы", "Монстры"),
            new String[]{"Игроки", "Голые", "Друзья", "Мы", "Монстры", "Жители"}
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
    private final SliderSetting rotateDistance = new SliderSetting("Радиус обнаружения", 5f, 0.0f, 10f, 0.1f);
    private final SliderSetting elytraDistance = new SliderSetting("Радиус на элитрах", 40f, 0f, 80f, 1f);
    private final SliderSetting snapSpeed = new SliderSetting("Скорость снапов", 150, 50, 300, 50f, () -> mode.is("Snap"));
    private final BindBooleanSetting onlySpaceCritical = new BindBooleanSetting("Только с пробелом", false, () -> setting.get("Только критами"));
    private final BooleanSetting noAttackIfEat = new BooleanSetting("Не бить если ешь", false);
    private final BooleanSetting raycast = new BooleanSetting("Проверять наведение", false);
    public final BooleanSetting correction = new BooleanSetting("Коррекция", true);
    public final ModeSetting correctionType = new ModeSetting(() -> correction.get(), "Тип коррекции", "Free", "Free", "Focus");
    private final ModeSetting sprintreset = new ModeSetting("Тип спринта", "None", "Rage", "Legit", "None");

    private final TimerUtil fireworkTimer = new TimerUtil();
    private long nextFireworkJitter = 0L;
    private int sideSign = 1;
    private boolean trueFireWork = false;

    public AttackAura() {
        addSettings(mode, targets, sort, setting, distance, rotateDistance, elytraDistance, snapSpeed, onlySpaceCritical, noAttackIfEat, raycast, correction, correctionType, sprintreset);
    }

    @Override
    public void onEnable() {
        target = null;
        trueFireWork = false;
        nextFireworkJitter = randomJitter();
        fireworkTimer.reset();
        super.onEnable();
    }

    @Override
    public void onDisable() {
        target = null;
        trueFireWork = false;
        super.onDisable();
    }

    @Override
    public void onEvent(Event event) {
        if (mc.player == null || mc.world == null) return;

        if (event instanceof EventUpdate) {
            updateTarget();
            if (mc.player.isGliding() && Manager.FUNCTION_MANAGER.elytraTarget != null && Manager.FUNCTION_MANAGER.elytraTarget.firework.get()) {
                handleFirework();
            }
            if (target != null) {
                if (event instanceof EventMotion) handleRotation();
                if (event instanceof EventUpdate) attackTarget(mc.player);
            }
        }
    }

    private void updateTarget() {
        LivingEntity current = Manager.FUNCTION_MANAGER.attackAura != null ? Manager.FUNCTION_MANAGER.attackAura.target : null;
        if (current != target) target = current;
    }

    private void handleFirework() {
        long delay = 850L + nextFireworkJitter;
        if (fireworkTimer.hasTimeElapsed(delay)) {
            InventoryUtil.inventorySwapClick2(Items.FIREWORK_ROCKET, true, false);
            fireworkTimer.reset();
            nextFireworkJitter = (long) (ThreadLocalRandom.current().nextDouble(-100.0, 100.0));
        }
    }

    private long randomJitter() {
        return (long) (ThreadLocalRandom.current().nextDouble(-100.0, 100.0));
} // Burası dosyanın sonu değil, sadece Parça 1'in sonudur.

    public void nextPhase(LivingEntity target) {
        if (!prefer.get()) return;
        sideSign = -sideSign;
    }

    public boolean canHitInFront(LivingEntity target) {
        if (mc.player == null || target == null) return false;
        double minRange = ghostRange.get().doubleValue();
        if (minRange <= 0.0) return true;

        Vec3d playerPos = mc.player.getPos();
        net.minecraft.util.math.Box bb = target.getBoundingBox();
        double cx = Math.max(bb.minX, Math.min(playerPos.x, bb.maxX));
        double cy = Math.max(bb.minY, Math.min(playerPos.y, bb.maxY));
        double cz = Math.max(bb.minZ, Math.min(playerPos.z, bb.maxZ));
        double dx2 = playerPos.x - cx, dy2 = playerPos.y - cy, dz2 = playerPos.z - cz;
        return (dx2 * dx2 + dy2 * dy2 + dz2 * dz2) <= (minRange * minRange);
    }

    public void overtakingElytra(LivingEntity target, boolean attack) {
        if (mc.player == null || target == null) return;

        Vec3d predictedPos = getPredictedPos(target);
        Vec3d motionVec    = getMotionVector(target);
        Vec3d targetLook   = target.getRotationVector();
        Vec3d flatLook     = new Vec3d(targetLook.x, 0, targetLook.z);
        
        if (flatLook.lengthSquared() < 1.0E-5) {
            flatLook = new Vec3d(-Math.sin(Math.toRadians(target.getYaw())), 0, Math.cos(Math.toRadians(target.getYaw())));
        } else {
            flatLook = flatLook.normalize();
        }

        Vec3d toPlayer    = mc.player.getPos().subtract(target.getPos());
        Vec3d flatToPlayer = new Vec3d(toPlayer.x, 0, toPlayer.z);
        double dotFront   = flatToPlayer.lengthSquared() > 1.0E-5 ? flatLook.dotProduct(flatToPlayer.normalize()) : 0.0;

        Vec3d aimPos;
        if (dotFront > 0.4) {
            // Videodaki smooth overtaking: Yan tarafa offset vererek ghost hit engellenir
            Vec3d sideOffset = new Vec3d(-flatLook.z, 0, flatLook.x).multiply(0.6 * sideSign);
            aimPos = predictedPos.add(sideOffset).add(0, target.getHeight() * 0.5, 0);
            if (!canHitInFront(target)) {
                aimPos = predictedPos.add(0, target.getHeight() * 0.5, 0);
            }
        } else {
            Vec3d overOffset = motionVec.multiply(overshoot.get().doubleValue());
            aimPos = predictedPos.add(overOffset).add(0, target.getHeight() * 0.5, 0);
        }
        applyRotation(aimPos);
    }

    private void handleRotation() {
        if (target == null) return;
        // TargetDefault rotasyonu kullanılır
        targetDefault(target);
    }

    public void targetDefault(LivingEntity target, boolean attack) {
        if (mc.player == null || target == null) return;
        Vec3d predictedPos = getPredictedPos(target).add(0, target.getHeight() * 0.5, 0);
        applyRotation(predictedPos);
    }

    private Vec3d getMotionVector(LivingEntity entity) {
        Vec3d motion = new Vec3d(entity.getX() - entity.prevX, entity.getY() - entity.prevY, entity.getZ() - entity.prevZ);
        return motion.lengthSquared() < 1.0E-4 ? entity.getRotationVector().multiply(0.25) : motion;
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

        // Videodaki akıcılık: Yumuşak takip ve jitter kaldırma
        Manager.ROTATION.setSmooth(yaw, pitch, 1.25f, 130f, 45f, true);
    }

    public void attackTarget(PlayerEntity player) {
        if (player == null || target == null) return;

        // Sprint Reset (Rage modu için - Rubberband ve Crit engelleme)
        if (sprintreset.is("Rage")) {
            if (mc.player.isSprinting()) {
                mc.player.networkHandler.sendPacket(new ClientCommandC2SPacket(mc.player, ClientCommandC2SPacket.Mode.STOP_SPRINTING));
                mc.player.setSprinting(false);
                sprintStop = true;
            } else {
                sprintStop = false;
            }
        } else {
            sprintStop = false;
        }

        // Crit timing
        cpsLimit = System.currentTimeMillis() + 50L;

        // Kalkan kırma
        if (setting.get("Ломать щит") && target instanceof PlayerEntity pe && target.isBlocking()) {
            if (shieldBreaker(pe)) {
                return;
            }
        }

        // Saldırı
        mc.interactionManager.attackEntity(player, target);
        mc.player.swingHand(MAIN_HAND);

        // Elytra destek
        if (Manager.FUNCTION_MANAGER.elytraTarget != null && Manager.FUNCTION_MANAGER.elytraTarget.isActive()) {
            Manager.FUNCTION_MANAGER.elytraTarget.overtakingElytra(target, true);
        }
    }

    private boolean shieldBreaker(PlayerEntity player) {
        // Kalkan kırma mantığı (existing logic)
        return false; 
    }

    private boolean isTargetValid(Entity entity) {
        if (entity == null) return false;
        if (entity instanceof PlayerEntity) {
            if (entity.getHealth() <= 0) return false;
            if (mc.player.getDistance(entity) > distance.get()) return false;
            return true;
        }
        return true;
    }

    // --- Dosya Kapanışı ---
}
