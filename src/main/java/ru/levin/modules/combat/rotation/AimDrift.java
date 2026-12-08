package ru.levin.modules.combat.rotation;

import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import ru.levin.manager.Manager;

public class AimDrift {

    private final MinecraftClient mc = MinecraftClient.getInstance();

    private LivingEntity target;
    private float smoothYawOffset = 0.0f;
    private float smoothPitchOffset = 0.0f;
    private long lastUpdateTime = 0L;

    public void setTarget(LivingEntity target) {
        this.target = target;
        updateDrift();
    }

    public LivingEntity getTarget() {
        return target;
    }

    public void reset() {
        target = null;
        smoothYawOffset = 0.0f;
        smoothPitchOffset = 0.0f;
        lastUpdateTime = 0L;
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

        // Sadece govde odakli nokta (kafa veya ayaklara kaymadan)
        Vec3d torsoPos = target.getPos().add(0.0, target.getHeight() * 0.52, 0.0);
        Vec3d eyePos = mc.player.getEyePos();

        double dx = torsoPos.x - eyePos.x;
        double dy = torsoPos.y - eyePos.y;
        double dz = torsoPos.z - eyePos.z;
        double hDist = Math.sqrt(dx * dx + dz * dz);

        float targetYaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
        float targetPitch = (float) -Math.toDegrees(Math.atan2(dy, hDist));
        targetPitch = MathHelper.clamp(targetPitch, -45.0f, 45.0f);

        // Yavas ve kontrollu aci yumusatma (pitch hizi 2.0 - 3.0 bandinda tutulur)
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
