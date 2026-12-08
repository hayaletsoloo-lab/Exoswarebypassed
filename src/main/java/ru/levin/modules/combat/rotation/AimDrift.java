package ru.levin.modules.combat.rotation;

import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.Vec3d;
import java.util.Random;

public class AimDrift {
    // Gövde sınırları (Kafaya asla çıkmaz, karın ile göğüs arası)
    private static final float VERTICAL_CENTRE = 0.68f; 
    private static final float VERTICAL_VARIANCE = 0.15f; 

    private LivingEntity target;
    private final float[] px = new float[4];
    private final float[] py = new float[4];
    private final float[] pz = new float[4];
    
    // Yumuşak geçiş (LERP) için mevcut noktalar
    private float curX = 0.08f;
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
    // 0.25f çok fazlaydı, 0.08f yaptık. Kafa daha az savrulacak.
    px[0] = (float) (random.nextGaussian() * 0.08f); 
    py[0] = VERTICAL_CENTRE + (float) (random.nextGaussian() * 0.08f);
    pz[0] = (float) (random.nextGaussian() * 0.08f);
}

public Vec3d getDriftPosition(LivingEntity entity, boolean isSwinging) {
    if (entity == null) return Vec3d.ZERO;

    tick++;
    // 4 tick çok hızlıydı, 6 tick yaptık ki kamera sakinleşsin.
    if (tick >= 6) {
        tick = 0;
        updateTargets();
    }

    // LERP hızını artırdık. Kamera hedef noktaya anında oturur, yaylanma yapmaz.
    float lerpSpeed = isSwinging ? 0.6f : 0.3f;

    curX += (px[0] - curX) * lerpSpeed;
    curY += (py[0] - curY) * lerpSpeed;
    curZ += (pz[0] - curZ) * lerpSpeed;

    double x = entity.getX() + (curX * entity.getWidth());
    double y = entity.getY() + (entity.getHeight() * curY);
    double z = entity.getZ() + (curZ * entity.getWidth());

    return new Vec3d(x, y, z);
}
