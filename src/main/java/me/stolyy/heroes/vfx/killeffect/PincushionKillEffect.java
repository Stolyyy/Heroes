package me.stolyy.heroes.vfx.killeffect;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Pincushion (GreenHood): his ult's volley - three waves of arrows arc in from the sky. Half of them thud into the
 * body (it jerks with every hit), the rest stick in the ground around it. Bristling with arrows, the body staggers
 * and drops to its knees.
 *
 * <p>The arrows are real, flying arrows: each is fired with the velocity that lands it on its mark after
 * {@code FLIGHT} ticks, so the client moves and turns it smoothly along its arc. Ground arrows stick in on their own;
 * one bound for the body is caught on its mark and held there by a tiny velocity along its flight, which keeps it
 * pointing the way it flew (an arrow at rest with no velocity snaps to facing straight ahead).
 */
final class PincushionKillEffect extends AbstractKillEffect {
    private static final int WAVES = 3, PER_WAVE = 8, WAVE_GAP = 7, FLIGHT = 12, KNEEL = 6, LINGER = 40;
    /** Vanilla arrow physics per tick. */
    private static final double GRAVITY = 0.05, DRAG = 0.99;
    private static final Particle.DustOptions BLOOD = new Particle.DustOptions(Color.fromRGB(150, 8, 12), 1.2f);

    PincushionKillEffect() {
        super("pincushion", "Pincushion");
    }

    @Override
    public void play(LivingEntity victim, Location at, Vector velocity) {
        ArmorStand body = KillFx.body(victim, at, KillFx::flinch);
        KillFx.afterLanding(body, at, velocity, 60, this::volley);
    }

    private static final class Shot {
        final Vector from, to;
        final int launch;
        final boolean inBody;
        Arrow arrow;
        Vector heading; // its direction when it hit
        boolean landed;

        Shot(Vector from, Vector to, int launch, boolean inBody) {
            this.from = from;
            this.to = to;
            this.launch = launch;
            this.inBody = inBody;
        }
    }

    /** The launch velocity that carries an arrow (vanilla drag and gravity) from {@code from} to {@code to} in {@code n} ticks. */
    static Vector launchVelocity(Vector from, Vector to, int n) {
        // Each tick it moves by v, then v *= DRAG, then v.y -= GRAVITY. So move i is v0*DRAG^i minus
        // GRAVITY * geometric(i - 1) downward; summing n moves gives the distances below.
        double s = 0, gsum = 0;
        for (int i = 0; i < n; i++) {
            s += Math.pow(DRAG, i);
            if (i > 0) gsum += GRAVITY * geometric(i - 1);
        }
        Vector d = to.clone().subtract(from);
        return new Vector(d.getX() / s, (d.getY() + gsum) / s, d.getZ() / s);
    }

    /** sum of DRAG^j for j in [0, k]. */
    private static double geometric(int k) {
        double t = 0;
        for (int j = 0; j <= k; j++) t += Math.pow(DRAG, j);
        return t;
    }

    private void volley(ArmorStand body) {
        World w = body.getWorld();
        Location feet = body.getLocation();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        double a = r.nextDouble(0, Math.PI * 2);
        Vector side = new Vector(Math.cos(a), 0, Math.sin(a)).multiply(10).add(new Vector(0, 14, 0)); // the archers' side
        List<Shot> shots = new ArrayList<>();
        for (int wave = 0; wave < WAVES; wave++) {
            for (int i = 0; i < PER_WAVE; i++) {
                boolean inBody = i % 2 == 0;
                Vector to = inBody
                        ? feet.toVector().add(new Vector(r.nextDouble(-0.25, 0.25), r.nextDouble(0.4, 1.7), r.nextDouble(-0.25, 0.25)))
                        : feet.toVector().add(new Vector(r.nextDouble(-2.6, 2.6), -0.3, r.nextDouble(-2.6, 2.6))); // a little into the ground
                Vector start = feet.toVector().add(side).add(new Vector(r.nextDouble(-3, 3), r.nextDouble(-1, 2), r.nextDouble(-3, 3)));
                // 1-indexed launch tick matches KillFx.loop age (1, 2, 3...) so every wave-0 arrow fires.
                shots.add(new Shot(start, to, wave * WAVE_GAP + i % 3 + 1, inBody));
            }
        }
        int lastLand = (WAVES - 1) * WAVE_GAP + 3 + FLIGHT;
        double[] sink = {0};
        Runnable cleanup = () -> {
            if (body.isValid()) body.remove();
            for (Shot s : shots) if (s.arrow != null && s.arrow.isValid()) s.arrow.remove();
        };
        KillFx.loop(w, age -> {
            for (Shot s : shots) {
                int t = age - s.launch;
                if (t == 0) {
                    Vector v = launchVelocity(s.from, s.to, FLIGHT);
                    s.arrow = w.spawn(s.from.toLocation(w), Arrow.class, ar -> {
                        KillFx.tag(ar);
                        ar.setSilent(true);
                        ar.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
                        ar.setInvulnerable(true);
                        ar.setVelocity(v);
                    });
                    KillFx.sound(s.from.toLocation(w), Sound.ENTITY_ARROW_SHOOT, 1.2f, (float) r.nextDouble(0.8, 1.2));
                    continue;
                }
                if (s.arrow == null || !s.arrow.isValid()) continue;
                if (s.landed) {
                    if (s.inBody) { // held in the body - it rides down as the body kneels
                        Location l = s.to.clone().subtract(new Vector(0, sink[0], 0)).toLocation(w);
                        s.arrow.teleport(l);
                        s.arrow.setVelocity(s.heading.clone().multiply(1.0E-3));
                    }
                    continue;
                }
                if (!s.inBody) { // flies until it sticks in the ground by itself
                    if (s.arrow.isInBlock() || t >= FLIGHT + 2) {
                        s.landed = true;
                        KillFx.sound(s.arrow.getLocation(), Sound.ENTITY_ARROW_HIT, 0.8f, (float) r.nextDouble(0.9, 1.2));
                    }
                    continue;
                }
                if (t < FLIGHT) continue;
                // On its mark: catch it there, still pointing along its flight.
                s.landed = true;
                s.heading = s.arrow.getVelocity().lengthSquared() > 1.0E-6 ? s.arrow.getVelocity().normalize()
                        : s.to.clone().subtract(s.from).normalize();
                s.arrow.setGravity(false);
                s.arrow.teleport(s.to.toLocation(w));
                s.arrow.setVelocity(s.heading.clone().multiply(1.0E-3));
                Location l = s.to.toLocation(w);
                if (body.isValid()) { // THWACK - it jerks
                    KillFx.sound(l, Sound.ENTITY_ARROW_HIT_PLAYER, 1.2f, (float) r.nextDouble(0.8, 1.1));
                    w.spawnParticle(Particle.DUST, l, 6, 0.08, 0.08, 0.08, 0, BLOOD);
                    body.setHeadPose(new EulerAngle(Math.toRadians(r.nextDouble(-35, 25)), Math.toRadians(r.nextDouble(-25, 25)), 0));
                    body.setRightArmPose(new EulerAngle(Math.toRadians(r.nextDouble(-120, -20)), 0, Math.toRadians(r.nextDouble(5, 40))));
                    body.setLeftArmPose(new EulerAngle(Math.toRadians(r.nextDouble(-120, -20)), 0, Math.toRadians(-r.nextDouble(5, 40))));
                }
            }
            int after = age - lastLand;
            if (after > 4 && after <= 4 + KNEEL && body.isValid()) { // staggers, then drops to its knees
                double t = (after - 4) / (double) KNEEL;
                sink[0] = 0.55 * t;
                body.setGravity(false);
                Location b = feet.clone().subtract(0, sink[0], 0);
                b.setYaw(feet.getYaw());
                body.teleport(b);
                body.setRightLegPose(new EulerAngle(Math.toRadians(-80 * t), 0, Math.toRadians(6)));
                body.setLeftLegPose(new EulerAngle(Math.toRadians(-80 * t), 0, Math.toRadians(-6)));
                body.setBodyPose(new EulerAngle(Math.toRadians(25 * t), 0, 0));
                body.setHeadPose(new EulerAngle(Math.toRadians(40 * t), 0, 0));
                body.setRightArmPose(new EulerAngle(Math.toRadians(-10), 0, Math.toRadians(10)));
                body.setLeftArmPose(new EulerAngle(Math.toRadians(-10), 0, Math.toRadians(-10)));
                if (after == 5) KillFx.sound(b, Sound.ENTITY_ARMOR_STAND_FALL, 1.4f, 0.7f);
            }
            if (after >= 4 + KNEEL + LINGER) {
                if (body.isValid()) {
                    w.spawnParticle(Particle.CLOUD, KillFx.chest(body), 12, 0.3, 0.4, 0.3, 0.02);
                }
                cleanup.run();
                return false;
            }
            return true;
        }, cleanup);
    }
}
