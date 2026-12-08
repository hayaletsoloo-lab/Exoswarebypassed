package com.yourclient.manager.rotation;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.util.MathHelper;

import java.util.Random;

public class AimDrift {
    private static final Minecraft mc = Minecraft.getMinecraft();
    private static final Random random = new Random();

    // Görsellerden alınan sabitler
    private static final int MIN_SEGMENT = 10;
    private static final int MAX_SEGMENT = 24;
    private static final float VERTICAL_CENTRE = 0.68f; // Göğüs hizası
    private static final float VERTICAL_VARIANCE = 0.1f; // Aşağı yukarı sapma payı
    private static final float SWING_TIGHTEN = 0.5f; // Vuruş anında titremeyi azaltma oranı

    private Entity target;
    private int owner = Integer.MIN_VALUE;
    
    // Yörünge kontrol noktaları (Spline için)
    private final float[] px = new float[4];
    private final float[] py = new float[4];
    private final float[] pz = new float[4];

    private float t; // Zamanlayıcı
    private final float step = 0.08f; // Görseldeki adım hızı
    
    // Mevcut rotasyon
    private float currentYaw;
    private float currentPitch;

    public AimDrift() {
        reset();
    }

    public void reset() {
        this.t = 0.0f;
        this.target = null;
        this.owner = Integer.MIN_VALUE;
        this.currentYaw = mc.thePlayer.rotationYaw;
        this.currentPitch = mc.thePlayer.rotationPitch;
        
        for (int i = 0; i < 4; i++) {
            px[i] = (random.nextFloat() * 2.0f - 1.0f) * 0.5f; // -0.5 ile 0.5 arası
            py[i] = (random.nextFloat() * 2.0f - 1.0f) * VERTICAL_VARIANCE;
            pz[i] = (random.nextFloat() * 2.0f - 1.0f) * 0.5f;
        }
    }

    // Hedef değiştiğinde görseldeki "Target" mantığı çalışır, yörünge sıfırlanır.
    public void setTarget(Entity newTarget) {
        if (this.target != newTarget) {
            this.target = newTarget;
            this.owner = newTarget != null ? newTarget.getEntityId() : Integer.MIN_VALUE;
            reset();
        }
    }

    /**
     * AttackAura içerisinden her tick çağrılmalıdır.
     * @param reach Vuruş menzili
     * @param isSwinging Vuruş anında mı? (Cooldown / Swing Tighten mantığı)
     * @return Hedefe bakılması gereken açılar (Yaw, Pitch)
     */
    public float[] updateRotation(float reach, boolean isSwinging) {
        if (target == null || mc.thePlayer == null) return null;

        // Zamanı ilerlet (Time / step)
        t += step;
        if (t > MIN_SEGMENT) {
            t = 0;
            // Segment yenilendiğinde yeni rastgele kontrol noktaları oluştur
            for (int i = 0; i < 4; i++) {
                px[i] = (random.nextFloat() * 2.0f - 1.0f) * 0.5f;
                py[i] = (random.nextFloat() * 2.0f - 1.0f) * VERTICAL_VARIANCE;
                pz[i] = (random.nextFloat() * 2.0f - 1.0f) * 0.5f;
            }
        }

        // Hitbox sınırlarını al
        float width = target.width;
        float height = target.height;

        // Görsellerdeki formül:
        // x = 0.5f + spline(px, t) * 0.5f * reach;
        float offsetX = 0.5f + spline(px, t) * 0.5f * width;
        float offsetZ = 0.5f + spline(pz, t) * 0.5f * width;
        
        // Y ekseninde VERTICAL_CENTRE + sapma
        float tighten = isSwinging ? SWING_TIGHTEN : 1.0f;
        float offsetY = VERTICAL_CENTRE + (spline(py, t) * VERTICAL_VARIANCE * tighten);

        // Hedefin dünya koordinatlarını hesapla
        double targetX = target.posX + (target.posX - target.lastTickPosX) * 1.0 - (target.posX - target.lastTickPosX) + offsetX;
        double targetY = target.posY + (target.posY - target.lastTickPosY) * 1.0 - (target.posY - target.lastTickPosY) + (height * offsetY);
        double targetZ = target.posZ + (target.posZ - target.lastTickPosZ) * 1.0 - (target.posZ - target.lastTickPosZ) + offsetZ;

        // Göz pozisyonundan hedefe olan fark
        double diffX = targetX - mc.thePlayer.posX;
        double diffY = targetY - (mc.thePlayer.posY + mc.thePlayer.getEyeHeight());
        double diffZ = targetZ - mc.thePlayer.posZ;

        // Yaw ve Pitch hesapla
        double dist = MathHelper.sqrt_double(diffX * diffX + diffZ * diffZ);
        float targetYaw = (float) (Math.atan2(diffZ, diffX) * 180.0D / Math.PI) - 90.0F;
        float targetPitch = (float) (-(Math.atan2(diffY, dist) * 180.0D / Math.PI));

        // Yumuşak geçiş (Aim Smoothness / Rotation Speed)
        // Intave ve Grim için hayati: Ani dönüş yerine yumuşak adımlarla gitmek.
        float yawDiff = MathHelper.wrapAngleTo180_float(targetYaw - currentYaw);
        float pitchDiff = MathHelper.wrapAngleTo180_float(targetPitch - currentPitch);

        // Dönüş hızı (Bu değeri sunucuya ve pingine göre kalibre etmelisin)
        float rotationSpeed = isSwinging ? 0.45f : 0.25f; 

        currentYaw += yawDiff * rotationSpeed;
        currentPitch += pitchDiff * rotationSpeed;

        // GCD (Mouse Sensitivity) FIX - Grim ve Intave için ZORUNLU
        currentYaw = applyGCD(currentYaw);
        currentPitch = applyGCD(currentPitch);

        // Pitch sınırları
        currentPitch = MathHelper.clamp_float(currentPitch, -90.0f, 90.0f);

        return new float[]{currentYaw, currentPitch};
    }

    /**
     * Basit bir Catmull-Rom Spline veya Sinüs interpolasyonu.
     * Hedefin etrafında pürüzsüz bir gezinti sağlar.
     */
    private float spline(float[] p, float time) {
        float normalizedT = time / MIN_SEGMENT;
        // Basit bir kosinüs interpolasyonu (Yumuşak döngü)
        return (float) (p[0] * Math.cos(normalizedT * Math.PI * 2) + 
                        p[1] * Math.sin(normalizedT * Math.PI * 2));
    }

    /**
     * GCD FIX (En önemli kısım)
     * Minecraft fare hassasiyeti, açıların belirli bir sayının katları olmasını zorunlu kılar.
     * Bunu yapmazsan Grim / Intave anında "AimBot" flag'i basar.
     */
    private float applyGCD(float angle) {
        float f = mc.gameSettings.mouseSensitivity * 0.6F + 0.2F;
        float f1 = f * f * f * 8.0F;
        return Math.round(angle / f1) * f1;
    }
}
