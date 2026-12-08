package ru.levin.modules.combat.rotation;

import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import java.util.Random;

public class AimDrift {
    // Gövde sınırları (Kafaya ve yere taşmayı sınırlamak için)
    private static final float VERTICAL_CENTRE = 0.68f;
    private static final float VERTICAL_VARIANCE = 0.15f;
    private static final float MIN_VERTICAL = 0.25f;
    private static final float MAX_VERTICAL = 0.85f;
    private static final float HORIZONTAL_SPREAD = 0.25f;

    private LivingEntity target;
    private float targetX = 0f;
    private float targetY = VERTICAL_CENTRE;
    private float targetZ = 0f;

    // Yumuşak geçiş (LERP) için mevcut noktalar
    private float curX = 0f;
    private float curY = VERTICAL_CENTRE;
    private float curZ = 0f;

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
        this.curX = 0f;
        this.curY = VERTICAL_CENTRE;
        this.curZ = 0f;
        updateTargets();
    }

    private void updateTargets() {
        // Gauss dağılımı ile insansı sapma ve gövde içi dikey sınırlandırma
        targetX = (float) (random.nextGaussian() * HORIZONTAL_SPREAD);
        float rawY = VERTICAL_CENTRE + (float) (random.nextGaussian() * VERTICAL_VARIANCE);
        targetY = MathHelper.clamp(rawY, MIN_VERTICAL, MAX_VERTICAL);
        targetZ = (float) (random.nextGaussian() * HORIZONTAL_SPREAD);
    }

    public Vec3d getDriftPosition(LivingEntity entity, boolean isSwinging) {
        if (entity == null) return Vec3d.ZERO;

        tick++;
        if (tick >= 4) {
            tick = 0;
            updateTargets();
        }

        // Vuruş anında daha hızlı toparla, boşta daha yumuşak süzül
        float lerpSpeed = isSwinging ? 0.35f : 0.08f;

        curX += (targetX - curX) * lerpSpeed;
        curY += (targetY - curY) * lerpSpeed;
        curZ += (targetZ - curZ) * lerpSpeed;

        double x = entity.getX() + (curX * entity.getWidth());
        double y = entity.getY() + (entity.getHeight() * curY);
        double z = entity.getZ() + (curZ * entity.getWidth());

        return new Vec3d(x, y, z);
    }
}
