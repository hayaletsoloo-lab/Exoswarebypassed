package ru.levin.modules.combat.rotation;

import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import ru.levin.manager.Manager;

import java.util.Random;

public class AimDrift {

    private final MinecraftClient mc = MinecraftClient.getInstance();
    private final Random random = new Random();

    // 4 kutulu PX (sag/sol), PY (yukari/asagi), PZ (on/arka) listeleri
    private final float[] pxList = {-0.14f, 0.12f, -0.08f, 0.16f};
    private final float[] pyList = {-0.06f, 0.08f, -0.04f, 0.05f};
    private final float[] pzList = {-0.10f, 0.09f, -0.12f, 0.07f};

    // Kutu icindeki yuzde oranlari (0.0 - 1.0 arasi, 0.5 orta)
    private float percentX = 0.5f;
    private float percentY = 0.58f;
    private float percentZ = 0.5f;

    // T sayaci (0.0 -> 1.0) ve step hizi
    private float progressT = 0.0f;
    private float stepSpeed = 0.08f;
    private int slotIndex = 0;

    private LivingEntity target;
    private int trackedTargetId = -1;
    private float smoothYawOffset = 0.0f;
    private float smoothPitchOffset = 0.0f;
    private long lastUpdateTime = 0L;

    public void setTarget(LivingEntity target) {
        if (target == null) {
            reset();
            return;
        }

        if (target.getId() != trackedTargetId) {
            trackedTargetId = target.getId();
            progressT = 0.0f;
            slotIndex = 0;
            rollBoxPercentages();
        }

        this.target = target;
        updateDrift();
    }

    public LivingEntity getTarget() {
        return target;
    }

    public void reset() {
        target = null;
        trackedTargetId = -1;
        progressT = 0.0f;
        slotIndex = 0;
        smoothYawOffset = 0.0f;
        smoothPitchOffset = 0.0f;
        lastUpdateTime = 0L;
    }

    private void rollBoxPercentages() {
        percentX = MathHelper.clamp(0.35f + random.nextFloat() * 0.30f, 0.0f, 1.0f);
        percentY = MathHelper.clamp(0.48f + random.nextFloat() * 0.20f, 0.0f, 1.0f);
        percentZ = MathHelper.clamp(0.35f + random.nextFloat() * 0.30f, 0.0f, 1.0f);
    }

    private void advanceTimer(float deltaSec) {
        stepSpeed = 0.05f + (float) (Math.random() * 0.05f);
        progressT += stepSpeed * (deltaSec * 20.0f);

        if (progressT >= 1.0f) {
            progressT = 0.0f;
            slotIndex = (slotIndex + 1) % 4;
            rollBoxPercentages();
        }
    }

    private Vec3d computeAimPoint(LivingEntity entity) {
        Box box = entity.getBoundingBox();

        double baseX = MathHelper.lerp(percentX, box.minX, box.maxX);
        double baseY = MathHelper.lerp(percentY, box.minY, box.maxY);
        double baseZ = MathHelper.lerp(percentZ, box.minZ, box.maxZ);

        // Govde odakli yukseklik dengesi (ayak 0, kafa 1 mantiginda orta-ust govde)
        double torsoY = entity.getY() + entity.getHeight() * 0.56;
        double blendedY = MathHelper.lerp(0.65, baseY, torsoY);

        float offsetX = pxList[slotIndex];
        float offsetY = pyList[slotIndex];
        float offsetZ = pzList[slotIndex];

        return new Vec3d(baseX + offsetX, blendedY + offsetY, baseZ + offsetZ);
    }

    private void updateDrift() {
        if (mc.player == null || target == null || !target.isAlive()) {
            return;
        }

        long now = System.currentTimeMillis();
        if (lastUpdateTime == 0L) {
            lastUpdateTime = now;
        }
        float deltaSec = Math.min(0.05f, (now - lastUpdateTime) / 1000.0f);
        lastUpdateTime = now;

        advanceTimer(deltaSec);

        Vec3d aimPos = computeAimPoint(target);
        Vec3d eyePos = mc.player.getEyePos();

        double dx = aimPos.x - eyePos.x;
        double dy = aimPos.y - eyePos.y;
        double dz = aimPos.z - eyePos.z;
        double hDist = Math.sqrt(dx * dx + dz * dz);

        float targetYaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
        float targetPitch = (float) -Math.toDegrees(Math.atan2(dy, hDist));
        targetPitch = MathHelper.clamp(targetPitch, -45.0f, 45.0f);

        // Kontrollu yaw ve pitch hizlari
        float yawSpeed = 18.0f + (float) (Math.random() * 6.0f);
        float pitchSpeed = 2.0f + (float) (Math.random() * 1.0f);

        float yawDiff = MathHelper.wrapDegrees(targetYaw - Manager.ROTATION.getYaw());
        float pitchDiff = targetPitch - Manager.ROTATION.getPitch();

        float maxYawStep = yawSpeed * deltaSec * 20.0f;
        float maxPitchStep = pitchSpeed * deltaSec * 20.0f;

        smoothYawOffset = MathHelper.clamp(yawDiff, -maxYawStep, maxYawStep);
        smoothPitchOffset = MathHelper.clamp(pitchDiff, -maxPitchStep, maxPitchStep);
    }

    public float getSmoothYawOffset() {
        return smoothYawOffset;
    }

    public float getSmoothPitchOffset() {
        return smoothPitchOffset;
    }
}
