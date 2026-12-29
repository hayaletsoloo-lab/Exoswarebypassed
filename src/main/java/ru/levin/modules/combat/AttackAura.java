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
