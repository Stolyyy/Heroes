package me.stolyy.heroes.ability.kit.flush;

import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Speed Remnant (SMASH). A remnant of him appears where he's standing and, {@code delay} behind him, does
 * everything he did: it runs his exact path and repeats every move at the same spot, aimed the same way - Lightning
 * Blitz (the bolt, and the dash through anyone in the way), jabs ({@code jab_reach}/{@code jab_damage}/
 * {@code jab_knockback}) and Speed Force Barrage (the run-up, every punch of the flurry, the finisher). Run up to
 * someone and barrage them, and a moment later the remnant runs up and barrages them again. Its hits do
 * {@code remnant_damage_multiplier} of his. It lasts {@code active_duration}; at the end lightning strikes it
 * ({@code lightning_effect}) and it bursts: {@code damage}/{@code knockback}/{@code vertical_knockback} within
 * {@code burst_radius}. Nothing the remnant does spends Speed Force.
 */
public class SpeedRemnant extends ActiveAbility {
    /** Something he did on a tick, for the remnant to do when it gets there. */
    private interface Action {}
    private record BoltShot(Location from, Vector dir, double range) implements Action {}
    private record JabThrow(Location eye, Vector dir) implements Action {}
    private record ConeHit(Location eye, Vector dir, double radius, double range, double damage, double knockback,
                           double vertical, boolean finisher) implements Action {}
    /** One tick of him: where he was, whether he was dashing, and what he did. */
    private record Frame(Location at, boolean dashing, List<Action> actions) {}

    private static final Particle.DustOptions SPARK = new Particle.DustOptions(Color.fromRGB(255, 205, 40), 1.0f);
    private static final EulerAngle GUARD_RIGHT = new EulerAngle(Math.toRadians(-80), Math.toRadians(-12), Math.toRadians(6));
    private static final EulerAngle GUARD_LEFT = new EulerAngle(Math.toRadians(-85), Math.toRadians(18), Math.toRadians(-6));
    private static final EulerAngle PUNCH = new EulerAngle(Math.toRadians(-90), 0, 0);

    private final int delayTicks;
    private final double damageMult, jabReach, jabDamage, jabKnockback, burstRadius, verticalKnockback;
    private final boolean lightningEffect;
    private final SoundEffect jabSound, finisherSound, burstSound;

    private @Nullable ArmorStand remnant;
    private final ArrayDeque<Frame> frames = new ArrayDeque<>();
    private List<Action> pending = new ArrayList<>();
    private final Set<UUID> dashHit = new HashSet<>();
    private @Nullable Location lastAt;
    private double stride;
    private int poseLeft, age;
    private boolean leftPunch;
    private int lastJabTick = Integer.MIN_VALUE;

    public SpeedRemnant(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.delayTicks = Math.max(1, (int) Math.round(Configs.requireDouble(this.config, "delay") * 20));
        this.damageMult = Configs.requireDouble(this.config, "remnant_damage_multiplier");
        this.jabReach = Configs.requireDouble(this.config, "jab_reach");
        this.jabDamage = Configs.requireDouble(this.config, "jab_damage");
        this.jabKnockback = Configs.requireDouble(this.config, "jab_knockback");
        this.burstRadius = Configs.requireDouble(this.config, "burst_radius");
        this.verticalKnockback = Configs.requireDouble(this.config, "vertical_knockback");
        this.lightningEffect = Configs.requireBoolean(this.config, "lightning_effect");
        this.jabSound = SoundEffect.optional(this.config, "visuals.jab_sound");
        this.finisherSound = SoundEffect.optional(this.config, "visuals.finisher_sound");
        this.burstSound = SoundEffect.optional(this.config, "visuals.burst_sound");
    }

    // ------------------------------------------------------------------ what he does (reported by his abilities)

    /** He fired Lightning Blitz (from {@link LightningBlitz}). */
    void recordBolt(Location from, Vector dir, double range) {
        if (isActive()) pending.add(new BoltShot(from.clone(), dir.clone(), range));
    }

    /** He jabbed (from {@link FlushListener}, only when his jab is really off cooldown). */
    void recordJab(Hero hero) {
        if (!isActive()) return;
        int tick = Bukkit.getCurrentTick();
        if (tick == lastJabTick) return; // one click can fire both the attack and the swing event
        lastJabTick = tick;
        Location eye = hero.getController().getEyeLocation();
        pending.add(new JabThrow(eye.clone(), eye.getDirection().normalize()));
    }

    /** A punch (or the finisher) of his Speed Force Barrage landed into its cone (from {@link SpeedForceBarrage}). */
    void recordCone(Location eye, Vector dir, double radius, double range, double damage, double knockback,
                    double vertical, boolean finisher) {
        if (isActive()) pending.add(new ConeHit(eye.clone(), dir.clone(), radius, range, damage, knockback, vertical, finisher));
    }

    // ------------------------------------------------------------------ the remnant

    @Override
    protected void onActivate(Hero hero) {
        Controller c = hero.getController();
        Location at = c.getLocation();
        at.setPitch(0f);
        removeRemnant();
        frames.clear();
        pending = new ArrayList<>();
        dashHit.clear();
        ArmorStand r = Afterimage.spawnStanding(hero, at);
        guard(r);
        remnant = r;
        lastAt = at.clone();
        stride = 0;
        poseLeft = 0;
        age = 0;
        at.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, at.clone().add(0, 1, 0), 40, 0.4, 0.8, 0.4, 0.2);
        c.sendActionBar(Component.text("Your remnant is right behind you - it does everything you do", NamedTextColor.YELLOW));
    }

    @Override
    protected void onActiveTick(Hero hero) {
        ArmorStand r = remnant;
        Controller c = hero.getController();
        if (r == null || !r.isValid()) {
            deactivateNow(hero);
            return;
        }
        if (c == null || c.getEntity() == null) return;
        age++;
        boolean dashing = hero.findAbility(LightningBlitz.class).map(LightningBlitz::isDashing).orElse(false);
        frames.addLast(new Frame(c.getLocation(), dashing, pending));
        pending = new ArrayList<>();
        if (frames.size() > delayTicks) replay(hero, c, r, frames.pollFirst());
        if (age % 3 == 0) {
            Location mid = r.getLocation().add(0, 1.0, 0);
            r.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, mid, 3, 0.3, 0.6, 0.3, 0.03);
            r.getWorld().spawnParticle(Particle.DUST, mid, 2, 0.3, 0.6, 0.3, 0, SPARK);
        }
    }

    /** The remnant reaches one of his ticks: it's where he was, facing how he faced, and does what he did. */
    private void replay(Hero hero, Controller c, ArmorStand r, Frame f) {
        Location at = f.at();
        Location prev = lastAt != null && lastAt.getWorld() == at.getWorld() ? lastAt : at;
        Location body = at.clone();
        body.setPitch(0f);
        r.teleport(body);
        r.setHeadPose(new EulerAngle(Math.toRadians(at.getPitch()), 0, 0));
        animate(r, prev, at);
        LivingEntity self = c.getEntity();
        if (f.dashing()) dashSweep(hero, self, prev, at);
        else dashHit.clear();
        for (Action a : f.actions()) act(hero, c, self, r, a);
        lastAt = at;
    }

    /** Runs like he ran: legs and arms swing with the distance covered, leaning in at speed. */
    private void animate(ArmorStand r, Location prev, Location at) {
        if (poseLeft > 0) {
            poseLeft--;
            return; // mid-punch: hold it
        }
        double dx = at.getX() - prev.getX(), dz = at.getZ() - prev.getZ();
        double moved = Math.sqrt(dx * dx + dz * dz);
        if (moved < 0.03) {
            guard(r);
            return;
        }
        stride += Math.min(moved, 1.5) * 1.6;
        double s = Math.sin(stride);
        double swing = Math.toRadians(50) * Math.min(1.0, moved / 0.3);
        r.setRightLegPose(new EulerAngle(s * swing, 0, 0));
        r.setLeftLegPose(new EulerAngle(-s * swing, 0, 0));
        r.setRightArmPose(new EulerAngle(-s * swing * 0.9, 0, Math.toRadians(6)));
        r.setLeftArmPose(new EulerAngle(s * swing * 0.9, 0, Math.toRadians(-6)));
        r.setBodyPose(new EulerAngle(Math.toRadians(8 + 10 * Math.min(1.0, moved / 0.6)), 0, 0));
    }

    private static void guard(ArmorStand r) {
        r.setBodyPose(new EulerAngle(Math.toRadians(6), 0, 0));
        r.setRightArmPose(GUARD_RIGHT);
        r.setLeftArmPose(GUARD_LEFT);
        r.setRightLegPose(new EulerAngle(Math.toRadians(-12), 0, Math.toRadians(4)));
        r.setLeftLegPose(new EulerAngle(Math.toRadians(14), 0, Math.toRadians(-4)));
    }

    /** Throws a punch - alternating fists, like a barrage. */
    private void punchPose(ArmorStand r, int hold) {
        leftPunch = !leftPunch;
        if (leftPunch) {
            r.setLeftArmPose(PUNCH);
            r.setRightArmPose(GUARD_RIGHT);
        } else {
            r.setRightArmPose(PUNCH);
            r.setLeftArmPose(GUARD_LEFT);
        }
        poseLeft = hold;
    }

    private void act(Hero hero, Controller c, LivingEntity self, ArmorStand r, Action a) {
        World w = r.getWorld();
        if (a instanceof BoltShot b) {
            hero.findAbility(LightningBlitz.class).ifPresent(blitz -> blitz.fireEchoBolt(hero, b.from(), b.dir(), b.range(), damageMult));
            punchPose(r, 4);
            w.spawnParticle(Particle.ELECTRIC_SPARK, b.from(), 10, 0.15, 0.15, 0.15, 0.12);
        } else if (a instanceof JabThrow j) {
            punchPose(r, 3);
            w.spawnParticle(Particle.ELECTRIC_SPARK, j.eye().clone().add(j.dir().clone().multiply(1.2)), 6, 0.1, 0.1, 0.1, 0.05);
            LivingEntity best = null;
            double bestD = Double.MAX_VALUE;
            for (LivingEntity v : Hitbox.box(j.eye(), j.dir(), 1.2, 1.8, jabReach).exclude(self).excludeTeammates(self).get()) {
                if (!GameManager.canTarget(self, v)) continue;
                double d = v.getLocation().distanceSquared(j.eye());
                if (d < bestD) {
                    bestD = d;
                    best = v;
                }
            }
            if (best != null) {
                hit(hero, best).damage(jabDamage * damageMult).knockback(jabKnockback).direction(j.dir()).execute();
                jabSound.play(best.getLocation(), c);
                w.spawnParticle(Particle.CRIT, best.getEyeLocation(), 8, 0.2, 0.2, 0.2, 0.2);
            }
        } else if (a instanceof ConeHit h) {
            punchPose(r, h.finisher() ? 6 : 2);
            for (LivingEntity v : Hitbox.cone(h.eye(), h.dir(), h.radius(), h.range()).exclude(self).excludeTeammates(self).get()) {
                var blow = hit(hero, v).damage(h.damage() * damageMult).knockback(h.knockback()).direction(h.dir());
                if (h.finisher()) blow.verticalKnockback(h.vertical());
                blow.execute();
                jabSound.play(v.getEyeLocation(), c);
                w.spawnParticle(Particle.ELECTRIC_SPARK, v.getLocation().add(0, v.getHeight() * 0.5, 0), h.finisher() ? 30 : 6, 0.3, 0.4, 0.3, 0.2);
            }
            Location fist = h.eye().clone().add(h.dir().clone().multiply(h.finisher() ? 2.5 : 1.5));
            if (h.finisher()) {
                w.spawnParticle(Particle.SONIC_BOOM, fist, 1, 0, 0, 0, 0);
                finisherSound.play(fist);
            } else {
                w.spawnParticle(Particle.ELECTRIC_SPARK, fist, 4, 0.3, 0.3, 0.3, 0.1);
            }
        }
    }

    /** Where he dashed, the remnant dashes through whoever is there now (each once per dash). */
    private void dashSweep(Hero hero, LivingEntity self, Location prev, Location at) {
        LightningBlitz blitz = hero.findAbility(LightningBlitz.class).orElse(null);
        if (blitz == null) return;
        Location from = prev.clone().add(0, 0.9, 0);
        Vector delta = at.toVector().subtract(prev.toVector());
        double len = delta.length();
        Vector dir = len > 1.0E-6 ? delta.multiply(1 / len) : at.getDirection().normalize();
        double radius = Math.max(0.3, blitz.getRadius());
        for (LivingEntity v : Hitbox.box(from, dir, radius * 2, radius * 2, len + radius).exclude(self).excludeTeammates(self).get()) {
            if (!dashHit.add(v.getUniqueId())) continue;
            hit(hero, v).damage(blitz.getDamage() * damageMult).knockback(blitz.getKnockback()).direction(dir).execute();
            v.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, v.getLocation().add(0, 1, 0), 12, 0.3, 0.4, 0.3, 0.2);
        }
        at.getWorld().spawnParticle(Particle.DUST, at.clone().add(0, 1, 0), 4, 0.2, 0.4, 0.2, 0, SPARK);
    }

    @Override
    protected void onDeactivate(Hero hero) {
        ArmorStand r = remnant;
        remnant = null;
        frames.clear();
        pending = new ArrayList<>();
        dashHit.clear();
        if (r == null) return;
        Controller c = hero.getController();
        LivingEntity self = c != null ? c.getEntity() : null;
        if (r.isValid() && self != null && !hero.isRespawning()) burst(hero, self, r.getLocation());
        if (r.isValid()) r.remove();
    }

    /** The end: lightning strikes the remnant and it bursts. */
    private void burst(Hero hero, LivingEntity self, Location at) {
        World w = at.getWorld();
        Location center = at.clone().add(0, 1.0, 0);
        if (lightningEffect) w.strikeLightningEffect(at);
        w.spawnParticle(Particle.ELECTRIC_SPARK, center, 60, 0.8, 1.0, 0.8, 0.3);
        w.spawnParticle(Particle.DUST, center, 30, 0.8, 1.0, 0.8, 0, SPARK);
        burstSound.play(center);
        for (LivingEntity v : Hitbox.sphere(center, burstRadius).exclude(self).excludeTeammates(self).get()) {
            hit(hero, v).damage(damage).knockback(knockback).verticalKnockback(verticalKnockback).fromLocation(at).execute();
        }
    }

    private void removeRemnant() {
        if (remnant != null && remnant.isValid()) remnant.remove();
        remnant = null;
    }

    @Override
    protected void onActiveOwnerLost(Hero hero) {
        removeRemnant();
    }
}
