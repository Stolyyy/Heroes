package me.stolyy.heroes.physics;

import org.bukkit.Location;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

/**
 * Shared velocity-replacement explosion self-launch math used by Railgunner's {@code Satchel} and
 * Charkole's {@code Fireball}.
 */
public final class ExplosionBoost {

    private ExplosionBoost() {}

    /**
     * Computes the launch velocity away from {@code center} toward {@code target}'s eye location,
     * linearly interpolated between {@code minVelocity} (at {@code radius}) and {@code maxVelocity}
     * (at {@code center}), with the standard {@code +0.2} Y lift when vertical velocity is below 0.2.
     */
    public static Vector computeVelocity(Location center, LivingEntity target, double radius,
                                         double minVelocity, double maxVelocity) {
        double dist = target.getLocation().distance(center);
        double factor = radius > 0 ? 1.0 - Math.min(1.0, dist / radius) : 1.0;
        double velocityStrength = minVelocity + ((maxVelocity - minVelocity) * factor);

        Vector direction = target.getEyeLocation().toVector().subtract(center.toVector());
        if (direction.lengthSquared() < 0.0001) direction = new Vector(0, 1, 0);
        direction.normalize();

        Vector finalVel = direction.multiply(velocityStrength);
        if (finalVel.getY() < 0.2) finalVel.setY(finalVel.getY() + 0.2);
        return finalVel;
    }

    /**
     * Like {@link #launch(Location, LivingEntity, double, double, double)}, but everyone within {@code innerRadius}
     * gets the full {@code maxVelocity}; it only fades to {@code minVelocity} between the two radii.
     */
    public static void launch(Location center, LivingEntity target, double innerRadius, double radius,
                              double minVelocity, double maxVelocity) {
        double outside = Math.max(0.0, target.getLocation().distance(center) - innerRadius);
        double fade = Math.min(1.0, outside / (radius - innerRadius));
        double strength = maxVelocity - (maxVelocity - minVelocity) * fade;
        Interactions.applyVelocity(target, computeVelocity(center, target, radius, strength, strength));
    }

    /** Replaces {@code target}'s velocity with {@link #computeVelocity}. */
    public static void launch(Location center, LivingEntity target, double radius,
                              double minVelocity, double maxVelocity) {
        Interactions.applyVelocity(target, computeVelocity(center, target, radius, minVelocity, maxVelocity));
    }
}
