package ru.levin.modules.combat.rotation;

import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.concurrent.ThreadLocalRandom;

public class AimDrift {
    private static final int MIN_SEGMENT = 12;
    private static final int MAX_SEGMENT = 26;
    private static final float VERTICAL_CENTRE = 0.62f;
    private static final float VERTICAL_REACH = 0.12f;
    private static final float SWING_TIGHTEN = 0.35f;
    private static final float MAX_HORIZ_NORM = 0.36f;

    private LivingEntity target;
    private float targetX = 0.0f;
    private float targetY = VERTICAL_CENTRE;
    private float targetZ = 0.0f;

    private float currX = 0.0f;
    private float currY = VERTICAL_CENTRE;
    private float currZ = 0.0f;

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
        this.segmentLength = ThreadLocalRandom.current().nextInt(MIN_SEGMENT, MAX_SEGMENT + 1);
        updateTargets(false);
    }

    private void updateTargets(boolean isSwinging) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        float horizScale = isSwinging ? (MAX_HORIZ_NORM * 0.50f) : MAX_HORIZ_NORM;
        float vertScale = isSwinging ? (VERTICAL_REACH * SWING_TIGHTEN) : VERTICAL_REACH;

        float gx = MathHelper.clamp((float) rng.nextGaussian() * 0.18f, -1.0f, 1.0f);
        float gz = MathHelper.clamp((float) rng.nextGaussian() * 0.18f, -1.0f, 1.0f);
        float gy = MathHelper.clamp((float) rng.nextGaussian() * 0.42f, -1.0f, 1.0f);

        this.targetX = gx * horizScale;
        this.targetZ = gz * horizScale;
        this.targetY = MathHelper.clamp(VERTICAL_CENTRE + (gy * vertScale), 0.30f, 0.84f);
        this.segmentLength = rng.nextInt(MIN_SEGMENT, MAX_SEGMENT + 1);
    }

    public Vec3d getDriftPosition(LivingEntity entity, boolean isSwinging) {
        if (entity == null) return Vec3d.ZERO;

        tick++;
        if (tick >= segmentLength) {
            tick = 0;
            updateTargets(isSwinging);
        }

        float blend = isSwinging ? 0.22f : 0.13f;
        currX += (targetX - currX) * blend;
        currY += (targetY - currY) * blend;
        currZ += (targetZ - currZ) * blend;

        double halfW = entity.getWidth() * 0.5;
        return new Vec3d(
                entity.getX() + (currX * halfW),
                entity.getY() + (entity.getHeight() * currY),
                entity.getZ() + (currZ * halfW)
        );
    }
}
