package me.stolyy.heroes.ability.kit.flush;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.physics.Targeting;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.BlockDisplayBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Speed Force Tornado (SECONDARY). For {@code windup_time} The Flush runs at {@code windup_speed} while a
 * whirlwind spins up around him - then he throws it. The tornado rolls forward along the ground the way
 * he's looking, pulling nearby enemies in and spinning them up its funnel, and breaks apart at the end,
 * launching everyone it caught.
 *
 * <p>The faster he really runs during the wind-up, the bigger it gets: the distance covered, against
 * {@code full_power_distance}, scales its size, pull and launch between {@code min_power} and
 * {@code max_power}.
 */
public class SpeedForceTornado extends BaseAbility {
    private static final Particle.DustOptions LIGHTNING = new Particle.DustOptions(Color.fromRGB(255, 215, 40), 1.1f);
    private static final Particle.DustOptions LIGHTNING_RED = new Particle.DustOptions(Color.fromRGB(230, 40, 30), 1.0f);
    private static final Particle.DustOptions WIND = new Particle.DustOptions(Color.fromRGB(220, 225, 235), 1.4f);

    private final int windupTicks;
    private final double windupSpeed, fullPowerDistance, minPower, maxPower;
    private final double tornadoSpeed, radius, height, pullRadius, pull, spin, lift;
    private final int lifeTicks, damageInterval, debrisCount;
    private final double launchKnockback, launchLift, launchDamage;
    private final SoundEffect windupSound, throwSound, loopSound, burstSound;

    private int windup;            // ticks of wind-up left (0 = not winding up)
    private double ranDistance;
    private Location lastPos;
    private final List<Tornado> tornadoes = new ArrayList<>();

    public SpeedForceTornado(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        windupTicks = Math.max(1, (int) Math.round(Configs.requireDouble(this.config, "windup_time") * 20));
        windupSpeed = Configs.requireDouble(this.config, "windup_speed");
        fullPowerDistance = Configs.requireDouble(this.config, "full_power_distance");
        minPower = Configs.requireDouble(this.config, "min_power");
        maxPower = Configs.requireDouble(this.config, "max_power");
        tornadoSpeed = Configs.requireDouble(this.config, "tornado_speed");
        lifeTicks = (int) Math.round(Configs.requireDouble(this.config, "tornado_time") * 20);
        radius = Configs.requireDouble(this.config, "tornado_radius");
        height = Configs.requireDouble(this.config, "tornado_height");
        pullRadius = Configs.requireDouble(this.config, "pull_radius");
        pull = Configs.requireDouble(this.config, "pull_strength");
        spin = Configs.requireDouble(this.config, "spin_strength");
        lift = Configs.requireDouble(this.config, "lift_strength");
        damageInterval = Math.max(1, (int) Math.round(Configs.requireDouble(this.config, "damage_interval") * 20));
        launchDamage = Configs.requireDouble(this.config, "launch_damage");
        launchKnockback = Configs.requireDouble(this.config, "launch_knockback");
        launchLift = Configs.requireDouble(this.config, "launch_vertical_knockback");
        debrisCount = Configs.requireInt(this.config, "debris");
        windupSound = SoundEffect.optional(this.config, "visuals.windup_sound");
        throwSound = SoundEffect.optional(this.config, "visuals.throw_sound");
        loopSound = SoundEffect.optional(this.config, "visuals.loop_sound");
        burstSound = SoundEffect.optional(this.config, "visuals.burst_sound");
    }

    @Override
    protected boolean canUse(Hero hero) {
        return windup == 0;
    }

    @Override
    public void perform(Hero hero) {
        Controller c = hero.getController();
        windup = windupTicks;
        ranDistance = 0;
        lastPos = c.getLocation();
        hero.getAttributes().addSpeedMultiplier(c, this, windupSpeed);
        windupSound.play(c.getLocation(), c);
    }

    @Override
    protected void onTick(Hero hero) {
        if (windup > 0) tickWindup(hero);
        for (Tornado t : new ArrayList<>(tornadoes)) {
            if (t.tick(hero)) tornadoes.remove(t);
        }
    }

    private void tickWindup(Hero hero) {
        Controller c = hero.getController();
        LivingEntity self = c != null ? c.getEntity() : null;
        if (self == null || hero.isRespawning()) {
            endWindup(hero);
            return;
        }
        Location now = self.getLocation();
        if (lastPos != null && lastPos.getWorld().equals(now.getWorld())) {
            double dx = now.getX() - lastPos.getX(), dz = now.getZ() - lastPos.getZ();
            ranDistance += Math.min(3.0, Math.sqrt(dx * dx + dz * dz)); // ignore teleports
        }
        lastPos = now;
        World w = self.getWorld();
        int done = windupTicks - windup;
        double grow = (done + 1) / (double) windupTicks;
        // A lightning streak behind him...
        w.spawnParticle(Particle.DUST, now.clone().add(0, 1.0, 0), 4, 0.25, 0.45, 0.25, 0, LIGHTNING);
        w.spawnParticle(Particle.DUST, now.clone().add(0, 0.8, 0), 2, 0.2, 0.4, 0.2, 0, LIGHTNING_RED);
        if (done % 2 == 0) w.spawnParticle(Particle.ELECTRIC_SPARK, now.clone().add(0, 1, 0), 4, 0.3, 0.5, 0.3, 0.15);
        // ...and the whirlwind spinning up around him, wider every tick.
        for (int k = 0; k < 10; k++) {
            double a = done * 0.9 + k * Math.PI * 2 / 10;
            double r = 0.6 + grow * 1.1;
            double y = 0.1 + (k % 5) * 0.4 * grow;
            w.spawnParticle(Particle.DUST, now.clone().add(Math.cos(a) * r, y, Math.sin(a) * r), 1, 0, 0, 0, 0, WIND);
        }
        if (--windup <= 0) throwIt(hero, self);
    }

    private void throwIt(Hero hero, LivingEntity self) {
        endWindup(hero);
        double t = fullPowerDistance <= 0 ? 1.0 : Math.min(1.0, ranDistance / fullPowerDistance);
        double power = minPower + (maxPower - minPower) * t;
        Vector dir = self.getLocation().getDirection().setY(0);
        if (dir.lengthSquared() < 1.0E-6) dir = new Vector(0, 0, 1);
        dir.normalize();
        Location start = self.getLocation().add(dir.clone().multiply(1.5));
        throwSound.play(start, hero.getController());
        tornadoes.add(new Tornado(hero, start, dir, power));
    }

    private void endWindup(Hero hero) {
        windup = 0;
        if (hero.getController() != null) hero.getAttributes().removeSpeedModifier(hero.getController(), this);
    }

    private List<LivingEntity> enemies(LivingEntity self, Location near, double range) {
        List<LivingEntity> out = new ArrayList<>();
        double r2 = range * range;
        if (GameManager.getEntityGame(self) != null) {
            for (LivingEntity e : Targeting.enemies(self, true)) {
                if (e.getWorld().equals(near.getWorld()) && e.getLocation().distanceSquared(near) <= r2) out.add(e);
            }
            return out;
        }
        for (Entity e : near.getWorld().getNearbyEntities(near, range, range, range)) {
            if (e instanceof LivingEntity le && PracticeManager.isDummy(le) && GameManager.canTarget(self, le)) out.add(le);
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------

    private final class Tornado {
        final World world;
        final Location pos;
        final Vector dir;
        final double power, r, h;
        final List<BlockDisplay> debris = new ArrayList<>();
        final Map<UUID, LivingEntity> caught = new HashMap<>();
        final Map<UUID, Integer> lastDamage = new HashMap<>();
        int age;

        Tornado(Hero hero, Location start, Vector dir, double power) {
            this.world = start.getWorld();
            this.pos = groundAt(start);
            this.dir = dir;
            this.power = power;
            this.r = radius * power;
            this.h = height * power;
            // Chunks of the ground it tears up, whirling in the funnel.
            Block under = pos.clone().add(0, -0.3, 0).getBlock();
            Material mat = under.getType().isAir() || !under.getType().isSolid() ? Material.DIRT : under.getType();
            for (int i = 0; i < debrisCount; i++) {
                float s = (float) (0.25 + Math.random() * 0.2);
                debris.add(BlockDisplayBuilder.create(pos)
                        .block(i % 3 == 0 ? Material.DIRT : mat)
                        .scale(s)
                        .translation(-s / 2, -s / 2, -s / 2)
                        .teleportDuration(1)
                        .persistent(false)
                        .spawn());
            }
            world.spawnParticle(Particle.BLOCK, pos.clone().add(0, 0.3, 0), 30, 0.8, 0.2, 0.8, 0.2, mat.createBlockData());
        }

        /** True when it's done. */
        boolean tick(Hero hero) {
            age++;
            Controller c = hero.getController();
            LivingEntity self = c != null ? c.getEntity() : null;
            if (self == null) {
                remove();
                return true;
            }
            // Roll forward, hugging the ground.
            Location next = pos.clone().add(dir.clone().multiply(tornadoSpeed));
            Location g = groundAt(next);
            if (Math.abs(g.getY() - pos.getY()) <= 3.0) next.setY(g.getY());
            pos.setX(next.getX());
            pos.setY(next.getY());
            pos.setZ(next.getZ());
            if (age % 10 == 1) loopSound.play(pos, c);

            draw();
            suck(hero, self);

            if (age >= lifeTicks) {
                burst(hero);
                remove();
                return true;
            }
            return false;
        }

        /** The funnel: rings that widen with height, spinning; lightning flickering through it. */
        private void draw() {
            int rings = 9;
            for (int i = 0; i < rings; i++) {
                double t = i / (double) (rings - 1);
                double y = t * h;
                double ringR = r * (0.35 + 0.75 * t);
                int points = 6 + i;
                for (int k = 0; k < points; k++) {
                    double a = age * (0.75 - 0.3 * t) + k * Math.PI * 2 / points + i * 0.5;
                    Location p = pos.clone().add(Math.cos(a) * ringR, y, Math.sin(a) * ringR);
                    world.spawnParticle(Particle.DUST, p, 1, 0.05, 0.05, 0.05, 0, WIND);
                    if ((k + age) % 4 == 0) world.spawnParticle(Particle.CLOUD, p, 0, -Math.sin(a) * 0.15, 0.05, Math.cos(a) * 0.15, 1);
                }
            }
            if (age % 2 == 0) {
                double y = Math.random() * h;
                double a = Math.random() * Math.PI * 2;
                Location p = pos.clone().add(Math.cos(a) * r * 0.5, y, Math.sin(a) * r * 0.5);
                world.spawnParticle(Particle.ELECTRIC_SPARK, p, 6, 0.2, 0.3, 0.2, 0.3);
                world.spawnParticle(Particle.DUST, p, 3, 0.15, 0.3, 0.15, 0, LIGHTNING);
            }
            world.spawnParticle(Particle.BLOCK, pos.clone().add(0, 0.2, 0), 3, r * 0.5, 0.1, r * 0.5, 0.1,
                    pos.clone().add(0, -0.3, 0).getBlock().getType().isAir() ? Material.DIRT.createBlockData()
                            : pos.clone().add(0, -0.3, 0).getBlock().getBlockData());
            for (int i = 0; i < debris.size(); i++) {
                BlockDisplay d = debris.get(i);
                if (!d.isValid()) continue;
                double frac = (i + 0.5) / debris.size();
                double a = age * 0.5 + i * 2.4;
                double y = (frac * 0.85 + 0.1 * Math.sin(age * 0.2 + i)) * h;
                double dr = r * (0.4 + 0.7 * frac);
                d.teleport(pos.clone().add(Math.cos(a) * dr, y, Math.sin(a) * dr));
            }
        }

        /** Anyone near gets dragged in, spun round the funnel and carried up it. */
        private void suck(Hero hero, LivingEntity self) {
            double pr = pullRadius * power;
            for (LivingEntity e : enemies(self, pos, pr + h)) {
                Vector rel = e.getLocation().toVector().subtract(pos.toVector());
                Vector flat = rel.clone().setY(0);
                double dist = flat.length();
                if (dist > pr || rel.getY() < -1.5 || rel.getY() > h + 1) continue;
                Vector in = dist > 1.0E-3 ? flat.clone().multiply(-1.0 / dist) : new Vector();
                Vector around = new Vector(-in.getZ(), 0, in.getX());
                double closeness = 1.0 - Math.min(1.0, dist / pr);
                Vector v = in.multiply(pull * power * (0.4 + closeness))
                        .add(around.multiply(spin * power))
                        .add(dir.clone().multiply(tornadoSpeed * 0.9));
                double targetY = Math.min(h * 0.8, rel.getY() + lift * power * 4);
                v.setY(rel.getY() < h * 0.8 ? lift * power * (0.5 + closeness) : (targetY - rel.getY()) * 0.2);
                Interactions.applyVelocity(e, v);
                e.setFallDistance(0);
                if (dist <= r + 0.5) {
                    caught.put(e.getUniqueId(), e);
                    Integer last = lastDamage.get(e.getUniqueId());
                    if (damage > 0 && (last == null || age - last >= damageInterval)) {
                        lastDamage.put(e.getUniqueId(), age);
                        hit(hero, e).damage(damage).execute();
                        world.spawnParticle(Particle.ELECTRIC_SPARK, e.getLocation().add(0, 1, 0), 5, 0.3, 0.4, 0.3, 0.2);
                    }
                }
            }
        }

        /** It breaks apart: everything it was holding gets flung out. */
        private void burst(Hero hero) {
            burstSound.play(pos, hero.getController());
            Location mid = pos.clone().add(0, h * 0.5, 0);
            world.spawnParticle(Particle.EXPLOSION, mid, 2, 0.5, h * 0.3, 0.5, 0);
            world.spawnParticle(Particle.CLOUD, mid, 40, r, h * 0.4, r, 0.15);
            world.spawnParticle(Particle.ELECTRIC_SPARK, mid, 40, r, h * 0.4, r, 0.5);
            for (LivingEntity e : caught.values()) {
                if (!e.isValid() || e.isDead()) continue;
                Vector out = e.getLocation().toVector().subtract(pos.toVector()).setY(0);
                if (out.lengthSquared() < 1.0E-4) out = dir.clone();
                hit(hero, e).damage(launchDamage).knockback(launchKnockback * power)
                        .verticalKnockback(launchLift * power).direction(out.normalize()).execute();
            }
            for (BlockDisplay d : debris) {
                if (!d.isValid()) continue;
                world.spawnParticle(Particle.BLOCK, d.getLocation(), 6, 0.1, 0.1, 0.1, 0.1, d.getBlock());
                d.remove();
            }
            debris.clear();
        }

        void remove() {
            for (BlockDisplay d : debris) if (d.isValid()) d.remove();
            debris.clear();
        }

        private Location groundAt(Location from) {
            RayTraceResult hit = from.getWorld().rayTraceBlocks(from.clone().add(0, 2.5, 0), new Vector(0, -1, 0), 8,
                    FluidCollisionMode.NEVER, true, b -> b.getType() != Material.BARRIER && b.getType() != Material.LIGHT);
            return hit != null ? hit.getHitPosition().toLocation(from.getWorld()) : from.clone();
        }
    }

    // ------------------------------------------------------------------------------------------

    @Override
    public boolean isIndependent() {
        return !tornadoes.isEmpty(); // a thrown tornado keeps going if he's eliminated
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        endWindup(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        endWindup(hero);
        for (Tornado t : tornadoes) t.remove();
        tornadoes.clear();
    }
}
