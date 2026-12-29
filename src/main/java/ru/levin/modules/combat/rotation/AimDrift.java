package ru.levin.modules.combat.rotation;

import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.concurrent.ThreadLocalRandom;

public class AimDrift {
    private static final int MIN_SEGMENT = 10;
    private static final int MAX_SEGMENT = 24;
    private static final float VERTICAL_CENTRE = 0.68f;
    private static final float VERTICAL_REACH = 0.14f;
    private static final float SWING_TIGHTEN = 0.30f;
    private static final float MAX_HORIZ_NORM = 0.42f;

    private LivingEntity target;
    private float targetX = 0.0f;
    private float targetY = VERTICAL_CENTRE;
    private float targetZ = 0.0f;

    private float currX = 0.0f;
    private float currY = VERTICAL_CENTRE;
    private float currZ = 0.0f;

    private float velX = 0.0f;
    private float velY = 0.0f;
    private float velZ = 0.0f;

    private float phase = 0.0f;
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
        this.currX = 0.0f;
        this.currY = VERTICAL_CENTRE;
        this.currZ = 0.0f;
        this.velX = 0.0f;
        this.velY = 0.0f;
        this.velZ = 0.0f;
        this.phase = ThreadLocalRandom.current().nextFloat() * MathHelper.TAU;
        this.segmentLength = ThreadLocalRandom.current().nextInt(MIN_SEGMENT, MAX_SEGMENT + 1);
        updateTargets(false);
    }

    private void updateTargets(boolean isSwinging) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        float horizScale = isSwinging ? (MAX_HORIZ_NORM * 0.42f) : MAX_HORIZ_NORM;
        float vertScale = isSwinging ? (VERTICAL_REACH * SWING_TIGHTEN) : VERTICAL_REACH;

        float gx = MathHelper.clamp((float) rng.nextGaussian() * 0.22f, -1.0f, 1.0f);
        float gz = MathHelper.clamp((float) rng.nextGaussian() * 0.22f, -1.0f, 1.0f);
        float gy = MathHelper.clamp((float) rng.nextGaussian() * 0.38f, -1.0f, 1.0f);

        this.targetX = gx * horizScale;
        this.targetZ = gz * horizScale;
        this.targetY = MathHelper.clamp(VERTICAL_CENTRE + (gy * vertScale), 0.32f, 0.84f);
        this.segmentLength = rng.nextInt(MIN_SEGMENT, MAX_SEGMENT + 1);
    }

    public Vec3d getDriftPosition(LivingEntity entity, boolean isSwinging) {
        if (entity == null) return Vec3d.ZERO;

        tick++;
        if (tick >= segmentLength) {
            tick = 0;
            updateTargets(isSwinging);
        }

        ThreadLocalRandom rng = ThreadLocalRandom.current();
        phase += isSwinging ? 0.07f : 0.11f;

        float microScale = isSwinging ? 0.015f : 0.045f;
        float desiredX = targetX + MathHelper.cos(phase) * microScale + (float) (rng.nextGaussian() * 0.008);
        float desiredZ = targetZ + MathHelper.sin(phase * 0.85f) * microScale + (float) (rng.nextGaussian() * 0.008);
        float desiredY = MathHelper.clamp(targetY + MathHelper.sin(phase * 0.6f) * (microScale * 0.5f), 0.28f, 0.86f);

        float stiffness = isSwinging ? 0.16f : 0.09f;
        float damping = isSwinging ? 0.72f : 0.78f;

        velX = (velX + (desiredX - currX) * stiffness) * damping;
        velY = (velY + (desiredY - currY) * stiffness) * damping;
        velZ = (velZ + (desiredZ - currZ) * stiffness) * damping;

        currX += velX;
        currY += velY;
        currZ += velZ;

        double halfW = entity.getWidth() * 0.5;
        return new Vec3d(
                entity.getX() + (currX * halfW),
                entity.getY() + (entity.getHeight() * currY),
                entity.getZ() + (currZ * halfW)
        );
    }

    public Vec3d getAdaptiveAimPoint(LivingEntity entity, boolean isAttackWindow, boolean rearTarget) {
        if (entity == null) return Vec3d.ZERO;

        Vec3d drifted = getDriftPosition(entity, isAttackWindow);
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        double horizJitter = rearTarget ? 0.035 : (isAttackWindow ? 0.012 : 0.025);
        double vertJitter = rearTarget ? 0.025 : (isAttackWindow ? 0.010 : 0.018);

        double jx = (rng.nextDouble() - 0.5) * horizJitter;
        double jy = (rng.nextDouble() - 0.5) * vertJitter;
        double jz = (rng.nextDouble() - 0.5) * horizJitter;

        double halfW = Math.max(0.15, entity.getWidth() * 0.45);
        double clampedX = MathHelper.clamp(drifted.x + jx, entity.getX() - halfW, entity.getX() + halfW);
        double clampedZ = MathHelper.clamp(drifted.z + jz, entity.getZ() - halfW, entity.getZ() + halfW);
        double clampedY = MathHelper.clamp(
                drifted.y + jy,
                entity.getY() + entity.getHeight() * 0.20,
                entity.getY() + entity.getHeight() * 0.85
        );

        return new Vec3d(clampedX, clampedY, clampedZ);
    }

    public float[] getAimAngles(Vec3d eyePos, LivingEntity entity, boolean isSwinging) {
        Vec3d aimPos = getDriftPosition(entity, isSwinging);
        double dx = aimPos.x - eyePos.x;
        double dy = aimPos.y - eyePos.y;
        double dz = aimPos.z - eyePos.z;
        double hDist = Math.max(0.05, Math.hypot(dx, dz));

        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
        float pitch = MathHelper.clamp((float) -Math.toDegrees(Math.atan2(dy, hDist)), -89.9f, 89.9f);
        return new float[]{yaw, pitch};
    }
}
