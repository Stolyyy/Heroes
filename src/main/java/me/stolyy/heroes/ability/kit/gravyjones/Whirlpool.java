package me.stolyy.heroes.ability.kit.gravyjones;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.physics.Targeting;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import me.stolyy.heroes.vfx.effect.VisualEffect;

/**
 * Whirlpool (SECONDARY). Opens a whirlpool where you aim (up to {@code range} blocks). For
 * {@code pull_duration} it drags enemies ({@code pull_strength}) toward its centre, spinning faster
 * as it builds. Then it erupts as a geyser: enemies inside are launched straight up
 * ({@code geyser_*}), and Gravy himself is launched ({@code self_launch}) if standing in it.
 *
 * <p>On a hero with {@link PowderKegs} it also drags his kegs in ({@code keg_pull_speed}) and the
 * geyser hits them for {@code geyser_keg_damage}; both keys are read for such a hero only.
 */
public class Whirlpool extends BaseAbility {
    private static final Particle.DustOptions DEEP = new Particle.DustOptions(Color.fromRGB(20, 80, 190), 1.5f);
    private static final Particle.DustOptions MID = new Particle.DustOptions(Color.fromRGB(40, 150, 220), 1.2f);
    private static final Particle.DustOptions FOAM = new Particle.DustOptions(Color.fromRGB(215, 240, 255), 1.0f);

    private final double range;
    private final double poolRadius;
    private final int pullTicks;
    private final double pullStrength;
    private final double geyserHeight;
    private final double geyserVertical;
    private final double selfLaunch;
    private final SoundEffect openSound, swirlSound, geyserSound;
    private final SoundEffect hitSound;
    private final VisualEffect hitVisual;

    private final List<Pool> pools = new ArrayList<>();
    private @Nullable PowderKegs kegs;
    private double kegPullSpeed;
    private int geyserKegDamage;

    public Whirlpool(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.range = Configs.requireDouble(this.config, "range");
        this.poolRadius = Configs.requireDouble(this.config, "pool_radius");
        this.pullTicks = (int) Math.round(Configs.requireDouble(this.config, "pull_duration") * Heroes.TICKS_PER_SECOND);
        this.pullStrength = Configs.requireDouble(this.config, "pull_strength");
        this.geyserHeight = Configs.requireDouble(this.config, "geyser_height");
        this.geyserVertical = Configs.requireDouble(this.config, "geyser_vertical_knockback");
        this.selfLaunch = Configs.requireDouble(this.config, "self_launch");
        this.openSound = SoundEffect.optional(this.config, "visuals.open_sound");
        this.swirlSound = SoundEffect.optional(this.config, "visuals.swirl_sound");
        this.geyserSound = SoundEffect.optional(this.config, "visuals.geyser_sound");
        this.hitSound = SoundEffect.optional(this.config, "visuals.hit_sound");
        this.hitVisual = VisualEffect.optional(this.config, "visuals.hit_visual");
    }

    @Override
    public void initialize(Hero hero) {
        kegs = hero.findAbility(PowderKegs.class).orElse(null);
        if (kegs == null) return;
        kegPullSpeed = Configs.requireDouble(this.config, "keg_pull_speed");
        geyserKegDamage = Configs.requireInt(this.config, "geyser_keg_damage");
    }

    @Override
    public void perform(Hero hero) {
        Controller controller = hero.getController();
        Location target = targetPoint(hero, controller.getEyeLocation());
        if (target == null) return;
        pools.add(new Pool(target));
        openSound.play(target, controller);
    }

    /** Where you aim (clamped to practice bounds), dropped onto the ground beneath it if reachable. */
    private @Nullable Location targetPoint(Hero hero, Location eye) {
        Vector dir = eye.getDirection();
        if (dir.lengthSquared() < 1.0E-9) return null;
        dir.normalize();
        double reach = PracticeManager.clampPracticeRange(hero, eye, dir, range);
        if (reach <= 0) return null;

        World world = eye.getWorld();
        RayTraceResult hit = world.rayTraceBlocks(eye, dir, reach, FluidCollisionMode.NEVER, true);
        Location aim = hit != null ? hit.getHitPosition().toLocation(world)
                : eye.clone().add(dir.clone().multiply(reach));
        RayTraceResult ground = world.rayTraceBlocks(aim.clone().add(0, 0.5, 0), new Vector(0, -1, 0), 24,
                FluidCollisionMode.NEVER, true);
        Location landed = ground != null ? ground.getHitPosition().toLocation(world).add(0, 0.05, 0) : aim;
        if (PracticeManager.isWithinPracticeBounds(hero, landed)) return landed;
        return PracticeManager.isWithinPracticeBounds(hero, aim) ? aim : null;
    }

    @Override
    protected void onTick(Hero hero) {
        for (Pool p : new ArrayList<>(pools)) {
            if (p.tick(hero)) pools.remove(p);
        }
    }

    @Override
    public boolean isIndependent() {
        return true;
    }

    @Override
    public void onOwnerLost(Hero hero) {
        pools.clear();
    }

    private final class Pool {
        private static final int GEYSER_TICKS = 14;
        private final World world;
        private final Location center;
        private double spin;
        private int age;

        Pool(Location center) {
            this.world = center.getWorld();
            this.center = center;
        }

        /** Returns true when finished. */
        boolean tick(Hero hero) {
            if (!PracticeManager.isWithinPracticeBounds(hero, center)) return true;
            age++;
            if (age <= pullTicks) {
                double build = age / (double) pullTicks;
                spin += 0.18 + 0.32 * build;
                drawSwirl(build);
                pull(hero, build);
                if (age % 12 == 1) swirlSound.play(center);
                return false;
            }
            int g = age - pullTicks;
            if (g == 1) erupt(hero);
            drawGeyser(g);
            return g >= GEYSER_TICKS;
        }

        private void drawSwirl(double build) {
            ThreadLocalRandom rng = ThreadLocalRandom.current();
            for (int i = 0; i < 28; i++) {
                double a = spin * 0.6 + Math.PI * 2 * i / 28;
                world.spawnParticle(Particle.DUST, center.clone().add(Math.cos(a) * poolRadius, 0.08, Math.sin(a) * poolRadius), 1, 0, 0, 0, 0, DEEP);
            }
            for (int arm = 0; arm < 4; arm++) {
                for (int k = 0; k <= 12; k++) {
                    double t = k / 12.0;
                    double r = poolRadius * (1 - t);
                    double a = spin + arm * Math.PI / 2 + t * 3.2;
                    Location p = center.clone().add(Math.cos(a) * r, 0.1 + t * 0.15, Math.sin(a) * r);
                    world.spawnParticle(Particle.DUST, p, 1, 0, 0, 0, 0, t < 0.5 ? MID : FOAM);
                    if (k % 4 == 0 && rng.nextDouble() < 0.6) world.spawnParticle(Particle.SPLASH, p, 1, 0.05, 0, 0.05, 0);
                }
            }
            for (int i = 0; i < 6; i++) {
                double a = -spin * 1.6 + Math.PI * 2 * i / 6;
                double h = 0.2 + 1.1 * build * (i / 6.0);
                world.spawnParticle(Particle.DUST, center.clone().add(Math.cos(a) * 0.45, h, Math.sin(a) * 0.45), 1, 0, 0, 0, 0, FOAM);
            }
            world.spawnParticle(Particle.BUBBLE_POP, center.clone().add(0, 0.3, 0), 3, 0.35, 0.2, 0.35, 0.02);
            world.spawnParticle(Particle.NAUTILUS, center.clone().add(0, 1.0, 0), 2, poolRadius * 0.6, 0.2, poolRadius * 0.6, 0.6);
            if (rng.nextDouble() < 0.7) {
                double a = rng.nextDouble() * Math.PI * 2;
                world.spawnParticle(Particle.FALLING_WATER, center.clone().add(Math.cos(a) * poolRadius, 0.6, Math.sin(a) * poolRadius), 2, 0.2, 0.2, 0.2, 0);
            }
        }

        private void pull(Hero hero, double build) {
            if (age % 2 != 0) return;
            Controller controller = hero.getController();
            LivingEntity self = controller != null ? controller.getEntity() : null;
            if (self != null) {
                for (LivingEntity enemy : Targeting.enemies(self, true)) {
                    if (!enemy.getWorld().equals(world)) continue;
                    if (!PracticeManager.isWithinPracticeBounds(hero, enemy.getLocation())) continue;
                    Vector to = center.toVector().subtract(enemy.getLocation().toVector());
                    double dy = Math.abs(to.getY());
                    to.setY(0);
                    double d = to.length();
                    if (d > poolRadius || dy > 3 || d < 0.4) continue;
                    Vector v = to.normalize().multiply(pullStrength * (0.6 + 0.4 * build));
                    v.setY(Math.max(enemy.getVelocity().getY(), -0.4));
                    Interactions.applyVelocity(enemy, v);
                }
            }
            if (kegs != null) kegs.pullKegs(center, poolRadius, kegPullSpeed * 2);
        }

        private void erupt(Hero hero) {
            geyserSound.play(center);
            Controller controller = hero.getController();
            LivingEntity self = controller != null ? controller.getEntity() : null;
            if (self != null) {
                for (LivingEntity enemy : Targeting.enemies(self, true)) {
                    if (!enemy.getWorld().equals(world)) continue;
                    if (!PracticeManager.isWithinPracticeBounds(hero, enemy.getLocation())) continue;
                    Vector to = enemy.getLocation().toVector().subtract(center.toVector());
                    double dy = to.getY();
                    to.setY(0);
                    if (to.length() > poolRadius + 0.5 || dy < -2 || dy > 4) continue;
                    boolean landed = hit(hero, enemy)
                            .damage(damage)
                            .knockback(knockback)
                            .verticalKnockback(geyserVertical)
                            .fromLocation(center)
                            .execute();
                    if (!landed) continue;
                    hitSound.play(enemy.getEyeLocation(), controller);
                    hitVisual.play(enemy.getEyeLocation());
                }
            }
            if (kegs != null) kegs.damageKegsNear(hero, center, poolRadius + 0.5, geyserKegDamage);

            // Gravy rides his own geyser only while alive and active, and not while his own deck cannon holds him.
            if (self != null && !hero.isEliminated() && !hero.isRespawning() && !DeckCannon.isManning(hero)) {
                Location me = self.getLocation();
                if (me.getWorld().equals(world)) {
                    Vector off = me.toVector().subtract(center.toVector());
                    double dy = off.getY();
                    off.setY(0);
                    if (off.length() <= poolRadius + 0.5 && dy >= -2 && dy <= 4) {
                        Vector forward = me.getDirection().setY(0);
                        if (forward.lengthSquared() > 1.0E-6) forward.normalize().multiply(0.3);
                        controller.setVelocity(forward.setY(selfLaunch));
                        controller.setFallDistance(0f);
                    }
                }
            }

            for (int i = 0; i < 36; i++) {
                double a = Math.PI * 2 * i / 36;
                Location p = center.clone().add(Math.cos(a) * poolRadius * 0.8, 0.2, Math.sin(a) * poolRadius * 0.8);
                world.spawnParticle(Particle.SPLASH, p, 4, 0.1, 0.1, 0.1, 0.2);
                world.spawnParticle(Particle.CLOUD, p, 1, 0.05, 0.05, 0.05, 0.08);
            }
        }

        private void drawGeyser(int g) {
            double top = geyserHeight * Math.min(1.0, g / 5.0);
            for (double y = 0; y <= top; y += 0.35) {
                double w = 0.35 + 0.25 * (y / geyserHeight);
                world.spawnParticle(Particle.DUST, center.clone().add(0, y, 0), 3, w, 0.1, w, 0, y > top - 1.2 ? FOAM : MID);
                if (g <= 6) world.spawnParticle(Particle.SPLASH, center.clone().add(0, y, 0), 2, w, 0.1, w, 0.1);
            }
            Location crown = center.clone().add(0, top, 0);
            world.spawnParticle(Particle.CLOUD, crown, 4, 0.6, 0.3, 0.6, 0.05);
            world.spawnParticle(Particle.FALLING_WATER, crown, 18, 1.6 + g * 0.1, 0.4, 1.6 + g * 0.1, 0);
            if (g <= 4) world.spawnParticle(Particle.SPLASH, crown, 30, 1.2, 0.3, 1.2, 0.3);
        }
    }
}
