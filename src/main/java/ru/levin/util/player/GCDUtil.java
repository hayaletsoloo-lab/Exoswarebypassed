package ru.levin.util.player;

import net.minecraft.util.math.MathHelper;
import ru.levin.manager.IMinecraft;

public class GCDUtil implements IMinecraft {
    public static float getSensitivity(float rotation) {
        float gcdValue = getGCDValue();
        return getDeltaMouse(rotation, gcdValue) * gcdValue;
    }

    public static float getGCDValue() {
        return getGCD() * 0.15f;
    }

    public static float getGCD() {
        float sens = (float) (mc.options.getMouseSensitivity().getValue() * 0.6 + 0.2);
        return sens * sens * sens * 8.0f;
    }

    public static float getDeltaMouse(float delta, float gcdValue) {
        return Math.round(delta / gcdValue);
    }

    public static float applySensitivityStep(float currentAngle, float targetAngle, float maxStep) {
        float delta = MathHelper.wrapDegrees(targetAngle - currentAngle);
        float clampedDelta = MathHelper.clamp(delta, -maxStep, maxStep);
        float quantized = getSensitivity(clampedDelta);
        return currentAngle + quantized;
    }

    public static float quantizeSpeed(float rawSpeed, float minSpeed, float maxSpeed) {
        float gcd = Math.max(0.0001f, getGCDValue());
        float clamped = MathHelper.clamp(rawSpeed, minSpeed, maxSpeed);
        float steps = Math.max(1.0f, Math.round(clamped / gcd));
        return MathHelper.clamp(steps * gcd, minSpeed, maxSpeed);
    }
}
