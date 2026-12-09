package ru.levin.modules.combat.rotation;

import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.Vec3d;
import java.util.Random;

public class AimDrift {
    private static final int MIN_SEGMENT = 10;
    private static final int MAX_SEGMENT = 24;
    private static final float VERTICAL_CENTRE = 0.68f; 
    private static final float VERTICAL_REACH = 0.15f;
    private static final float SWING_TIGHTEN = 0.4f;

    private int owner = Integer.MIN_VALUE;

    private LivingEntity target;
    private final float[] px = new float[4];
    private final float[] py = new float[4];
    private final float[] pz = new float[4];

    private float t;
    private float step = 0.08f;
    
    public float x = 0.5f;
    public float y = VERTICAL_CENTRE;
    public float z = 0.5f;

    public float x = 0.5f + spline(px, t) * 0.5f * reach;
    public float y = 0.5f + spline(py, t) * 0.5f * reach;
    public float z = VERTICAL_CENTRE + spline(pz, t) * VERTICAL_CENTRE * reach;
        
    
    private final Random random = new Random();
    private int tick = 0;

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
        updateTargets(false);
    }

    private void updateTargets(boolean isSwinging) {
        //kendi elimle yazmayi denedim
        float currentReach = isSwinging ? (VERTICAL_REACH * SWING_TIGHTEN) : VERTICAL_REACH;
        px[0] = (float) (random.nextGaussian() * 0.5f); 
        py[0] = VERTICAL_CENTRE + (float) (random.nextGaussian() * currentReach);
        pz[0] = (float) (random.nextGaussian() * 0.5f);
    }

    public Vec3d getDriftPosition(LivingEntity entity, boolean isSwinging) {
        if (entity == null) return Vec3d.ZERO;

        tick++;
        if (tick >= 6) {
            tick = 0;
            updateTargets(isSwinging);
        }

        float lerpSpeed = isSwinging ? 0.6f : 0.3f;

        x += (px[0] - x) * lerpSpeed;
        y += (py[0] - y) * lerpSpeed;
        z += (pz[0] - z) * lerpSpeed;

        double x = entity.getx() + (x * entity.getWidth());
        double y = entity.gety() + (entity.getHeight() * y);
        double z = entity.getz() + (z * entity.getWidth());

        return new Vec3d(x, y, z);
    }
}
