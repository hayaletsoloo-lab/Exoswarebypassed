package ru.levin.modules.combat.rotation;

import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import ru.levin.manager.Manager;

import java.util.Random;

public class AimDrift {
    private static final int MIN_SEGMENT = 10;
    private static final int MAX_SEGMENT = 24;
    private static final float VERTICAL_CENTRE = 0.68f;
    private static final float VERTICAL_REACH = 0.15f;
    private static final float SWING_TIGHTEN = 0.4f;

    private final MinecraftClient mc = MinecraftClient.getInstance();
    private final Random random = new Random();

    private LivingEntity target;
    private final float[] px = new float[4];
    private final float[] py = new float[4];
    private final float[] pz = new float[4];

    public float x = 0.5f;
    public float y = VERTICAL_CENTRE;
    public float z = 0.5f;

    private float currentYaw = 0.0f;
    private float currentPitch = 0.0f;
    private boolean initialized = false;
    private int tick = 0;
    private int segmentLength = MIN_SEGMENT;

    public AimDrift() {
        reset();
    }

    public void setTarget(LivingEntity newTarget) {
        if (this.target != newTarget) {
            this.target = newTarget;
            reset();
        }
    }

    private void reset() {
        this.tick = 0;
        this.x = 0.5f;
        this.y = VERTICAL_CENTRE;
        this.z = 0.5f;
        this.initialized = false;
        this.segmentLength = nextSegmentLength();
        updateTargets(false);
    }

    private int nextSegmentLength() {
        return MIN_SEGMENT + random.nextInt(MAX_SEGMENT - MIN_SEGMENT + 1);
    }

    private void updateTargets(boolean isSwinging) {
        float currentReach = isSwinging ? (VERTICAL_REACH * SWING_TIGHTEN) : VERTICAL_REACH;
        px[0] = (float) (random.nextGaussian() * 0.5f);
        py[0] = VERTICAL_CENTRE + (float) (random.nextGaussian() * currentReach);
        pz[0] = (float) (random.nextGaussian() * 0.5f);
    }

    public Vec3d getDriftPosition(LivingEntity entity, boolean isSwinging) {
        if (entity == null) return Vec3d.ZERO;

        tick++;
        if (tick >= segmentLength) {
            tick = 0;
            segmentLength = nextSegmentLength();
            updateTargets(isSwinging);
        }

        float lerpSpeed = isSwinging ? 0.6f : 0.3f;

        x += (px[0] - x) * lerpSpeed;
        y += (py[0] - y) * lerpSpeed;
        z += (pz[0] - z) * lerpSpeed;

        return new Vec3d(
                entity.getX() + (x * entity.getWidth()),
                entity.getY() + (entity.getHeight() * y),
                entity.getZ() + (z * entity.getWidth())
        );
    }

    public float[] computeAngles(LivingEntity entity, boolean isSwinging) {
        if (entity == null || mc.player == null) {
            return new float[]{currentYaw, currentPitch};
        }

        Vec3d aimPos = getDriftPosition(entity, isSwinging);
        Vec3d eyePos = mc.player.getEyePos();

        double dx = aimPos.x - eyePos.x;
        double dy = aimPos.y - eyePos.y;
        double dz = aimPos.z - eyePos.z;
        double hDist = Math.hypot(dx, dz);

        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0F;
        float pitch = MathHelper.clamp((float) -Math.toDegrees(Math.atan2(dy, hDist)), -89.9f, 89.9f);

        currentYaw = yaw;
        currentPitch = pitch;
        initialized = true;

        return new float[]{currentYaw, currentPitch};
    }

    public void applyRotation(LivingEntity entity, boolean isSwinging) {
        if (entity == null || mc.player == null) return;

        if (!initialized) {
            currentYaw = Manager.ROTATION.getYaw();
            currentPitch = Manager.ROTATION.getPitch();
            initialized = true;
        }

        float[] angles = computeAngles(entity, isSwinging);
        Manager.ROTATION.set(angles[0], angles[1]);
    }

    public float getYaw() {
        return currentYaw;
    }

    public float getPitch() {
        return currentPitch;
    }
}
