package me.stolyy.heroes.ability.kit.gravyjones;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

/**
 * Flintlock (passive on a key, DROP/Q by default). An instant pistol shot along your aim, up to
 * {@code range} blocks. It's a keg trigger first: whichever is nearer along the line - a powder
 * keg or an enemy - takes the shot. A keg on the ground loses {@code keg_damage} HP (enough to set
 * off a 1 HP keg and the whole chain), a keg under a Powder Parrot goes off at once; an enemy takes
 * only a light {@code damage}/{@code knockback}.
 */
public class Flintlock extends BaseAbility {
    private final double range;
    private final int kegDamage;
    private final double airKegDamage; // a keg shot in mid-air blows for this, not its full blast
    private final SoundEffect shotSound, hitSound;
    private PowderKegs kegs;

    public Flintlock(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.range = Configs.requireDouble(this.config, "range");
        this.kegDamage = Configs.requireInt(this.config, "keg_damage");
        this.airKegDamage = Configs.requireDouble(this.config, "air_keg_damage");
        this.shotSound = SoundEffect.optional(this.config, "visuals.shot_sound");
        this.hitSound = SoundEffect.optional(this.config, "visuals.hit_sound");
    }

    private PowderKegs kegs(Hero hero) {
        if (kegs == null) kegs = hero.requireAbility(PowderKegs.class);
        return kegs;
    }

    @Override
    public void perform(Hero hero) {
        Controller controller = hero.getController();
        Location eye = controller.getEyeLocation();
        World world = eye.getWorld();
        Vector dir = eye.getDirection().normalize();

        RayTraceResult wall = world.rayTraceBlocks(eye, dir, range, FluidCollisionMode.NEVER, true);
        double reach = wall != null ? wall.getHitPosition().distance(eye.toVector()) : range;

        LivingEntity self = controller.getEntity();
        LivingEntity enemy = null;
        double enemyAt = Double.MAX_VALUE;
        for (LivingEntity victim : Hitbox.box(eye, dir, 0.4, 0.4, reach)
                .exclude(self).excludeTeammates(self).checkWalls(true).pierce(false).get()) {
            double d = victim.getLocation().add(0, victim.getHeight() / 2, 0).toVector().subtract(eye.toVector()).dot(dir);
            if (d < enemyAt) {
                enemyAt = d;
                enemy = victim;
            }
        }
        PowderKegs.RayKeg keg = kegs(hero).firstKegOnRay(world, eye.toVector(), dir, reach);

        double end;
        if (keg != null && keg.distance() <= enemyAt) {
            end = keg.distance();
            kegs(hero).shootKeg(hero, keg.keg(), kegDamage, airKegDamage);
        } else if (enemy != null) {
            end = enemyAt;
            hit(hero, enemy).damage(damage).knockback(knockback).direction(dir).execute();
            hitSound.play(enemy.getEyeLocation(), controller);
        } else {
            end = reach;
        }

        // Muzzle flash, smoke trail and a spark where it landed.
        Location muzzle = eye.clone().add(dir.clone().multiply(0.8)).subtract(0, 0.2, 0);
        world.spawnParticle(Particle.FLAME, muzzle, 4, 0.05, 0.05, 0.05, 0.02);
        world.spawnParticle(Particle.LARGE_SMOKE, muzzle, 3, 0.05, 0.05, 0.05, 0.02);
        for (double d = 1.0; d < end; d += 0.5) {
            world.spawnParticle(Particle.SMOKE, eye.clone().add(dir.clone().multiply(d)), 1, 0.01, 0.01, 0.01, 0);
        }
        world.spawnParticle(Particle.CRIT, eye.clone().add(dir.clone().multiply(end)), 8, 0.1, 0.1, 0.1, 0.2);
        shotSound.play(eye, controller);
    }
}
