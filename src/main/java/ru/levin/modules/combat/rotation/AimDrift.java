package ru.levin.modules.combat.rotation;

import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import java.util.Random;

public class AimDrift {
    private static final int MIN_SEGMENT = 10;
    private static final int MAX_SEGMENT = 24;
    
    private static final float VERTICAL_CENTRE = 0.68f; // Göğüs hizası
    private static final float VERTICAL_VARIANCE = 0.1f; 
    
    private LivingEntity target;
    private final float[] px = new float[4];
    private final float[] py = new float[4];
    private final float[] pz = new float[4];
    
    private float t;
    private final float step = 0.08f;
    private final Random random = new Random();

    public AimDrift() {
        this.t = 0.0f;
        for (int i = 0; i < 4; i++) {
            px[i] = (random.nextFloat() * 2.0f - 1.0f) * 0.5f;
            py[i] = (random.nextFloat() * 2.0f - 1.0f) * VERTICAL_VARIANCE;
            pz[i] = (random.nextFloat() * 2.0f - 1.0f) * 0.5f;
        }
    }

    // Hedef değiştiğinde yörüngeyi sıfırlar (Target: Kime bakıyoruz kuralı)
    public void setTarget(LivingEntity newTarget) {
        if (this.target != newTarget) {
            this.target = newTarget;
            this.t = 0.0f;
            for (int i = 0; i < 4; i++) {
                px[i] = (random.nextFloat() * 2.0f - 1.0f) * 0.5f;
                py[i] = (random.nextFloat() * 2.0f - 1.0f) * VERTICAL_VARIANCE;
                pz[i] = (random.nextFloat() * 2.0f - 1.0f) * 0.5f;
            }
        }
    }

    public Vec3d getDriftPosition(LivingEntity entity, boolean isSwinging) {
        if (entity == null) return Vec3d.ZERO;

        // Zamanı ilerlet (Time: t ve step)
        t += step;
        if (t > MAX_SEGMENT) {
            t = 0;
            for (int i = 0; i < 4; i++) {
                px[i] = (random.nextFloat() * 2.0f - 1.0f) * 0.5f;
                py[i] = (random.nextFloat() * 2.0f - 1.0f) * VERTICAL_VARIANCE;
                pz[i] = (random.nextFloat() * 2.0f - 1.0f) * 0.5f;
            }
        }

        double x = entity.getX();
        double y = entity.getY();
        double z = entity.getZ();
        
        float width = entity.getWidth();
        float height = entity.getHeight();

        // Vuruş anında titremeyi azalt (Cooldown - Swing Tighten)
        float tighten = isSwinging ? 0.5f : 1.0f;

        // Görsellerdeki Spline denklemleri:
        float offX = spline(px, t) * 0.5f * width * tighten;
        float offZ = spline(pz, t) * 0.5f * width * tighten;
        float offY = VERTICAL_CENTRE + (spline(py, t) * VERTICAL_VARIANCE * tighten);

        return new Vec3d(x + offX, y + (height * offY), z + offZ);
    }

    private float spline(float[] p, float time) {
        float normalizedT = (float) (time / (Math.PI * 2));
        // Sinüs/Kosinüs tabanlı yumuşak yörünge (Spline)
        return (float) (p[0] * Math.cos(normalizedT * Math.PI * 2) + p[1] * Math.sin(normalizedT * Math.PI * 2));
    }
}
