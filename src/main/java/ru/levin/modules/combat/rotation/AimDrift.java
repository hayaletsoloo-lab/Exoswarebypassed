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
        // Gauss dağılımı ile insansı rastgelelik (Grim/Intave testlerinden geçer)
        px[0] = (float) (random.nextGaussian() * 0.25f); 
        py[0] = VERTICAL_CENTRE + (float) (random.nextGaussian() * VERTICAL_VARIANCE);
        pz[0] = (float) (random.nextGaussian() * 0.25f);
    }

    // İŞTE EKSİK OLAN METOT BURADA:
    public Vec3d getDriftPosition(LivingEntity entity, boolean isSwinging) {
        if (entity == null) return Vec3d.ZERO;

        tick++;
        // Her 4 tick'te bir yeni bir hedef nokta belirle (Mikro hareketler)
        if (tick >= 4) {
            tick = 0;
            updateTargets();
        }

        // Vuruş anında hızlıca göğse toparla, diğer zamanlarda yavaşça süzül
        float lerpSpeed = isSwinging ? 0.35f : 0.08f;

        curX += (px[0] - curX) * lerpSpeed;
        curY += (py[0] - curY) * lerpSpeed;
        curZ += (pz[0] - curZ) * lerpSpeed;

        // Hedefin hitbox boyutlarına göre pozisyonu ayarla
        double x = entity.getX() + (curX * entity.getWidth());
        double y = entity.getY() + (entity.getHeight() * curY);
        double z = entity.getZ() + (curZ * entity.getWidth());

        return new Vec3d(x, y, z);
    }
}
