package me.stolyy.heroes.ability.kit.tinmanator;

import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.ability.kit.KitStatus;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.VectorUtil;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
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
 * Minigun (SMASH). He plants the minigun for {@code active_duration}: rooted in place, and nothing
 * can knock him back. After {@code spin_up} of the barrels winding up it fires on its own wherever
 * he aims - {@code bullets_per_tick} rounds a tick, each a hitscan up to {@code range} with
 * {@code spread_deg} of spray, for {@code damage}/{@code knockback} a hit. The knockback per round is
 * small, but a stream of it shoves people back.
 */
public class TermMinigun extends ActiveAbility {
    private static final Object ROOT_KEY = new Object();

    private final int spinUpTicks;
    private final int bulletsPerTick;
    private final double range, spreadDeg, bulletWidth;
    private final SoundEffect spinSound, fireSound, endSound;

    private int activeTicks;

    public TermMinigun(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.spinUpTicks = (int) Math.round(Configs.requireDouble(this.config, "spin_up") * 20);
        this.bulletsPerTick = Math.max(1, Configs.requireInt(this.config, "bullets_per_tick"));
        this.range = Configs.requireDouble(this.config, "range");
        this.spreadDeg = Configs.requireDouble(this.config, "spread_deg");
        this.bulletWidth = Configs.requireDouble(this.config, "bullet_width");
        this.spinSound = SoundEffect.optional(this.config, "visuals.spin_sound");
        this.fireSound = SoundEffect.optional(this.config, "visuals.fire_sound");
        this.endSound = SoundEffect.optional(this.config, "visuals.end_sound");
    }

    @Override
    protected void onActivate(Hero hero) {
        Controller controller = hero.getController();
        hero.findAbility(Motorcycle.class).ifPresent(m -> m.dismount(hero, false)); // off the bike to plant it
        activeTicks = 0;
        hero.getAttributes().addSpeedMultiplier(controller, ROOT_KEY, 0.0);
        hero.getAttributes().addKnockbackTakenMultiplier(ROOT_KEY, 0.0);
        StatusEffects.applyTo(controller.getEntity(), KitStatus.timed("root", (activeDuration + 100) / 1000.0), ROOT_KEY, hero, null); // planted: no jumps
        hero.suppressPrimary((int) (activeDuration / 50) + 2);
        controller.setVelocity(new Vector(0, Math.min(0, controller.getVelocity().getY()), 0));
        CosmeticManager.setHeldModel(hero, "minigun");
        spinSound.play(controller.getLocation());
    }

    @Override
    protected void onActiveTick(Hero hero) {
        Controller controller = hero.getController();
        activeTicks++;
        // Planted: no sliding around (falling still happens).
        controller.setVelocity(new Vector(0, Math.min(0, controller.getVelocity().getY()), 0));

        Location eye = controller.getEyeLocation();
        World world = eye.getWorld();
        Vector look = eye.getDirection().normalize();
        Location muzzle = eye.clone().add(look.clone().multiply(1.0)).add(0, -0.35, 0);
        if (activeTicks <= spinUpTicks) {
            if (activeTicks % 3 == 0) world.spawnParticle(Particle.SMOKE, muzzle, 2, 0.08, 0.08, 0.08, 0.01);
            return;
        }

        LivingEntity self = controller.getEntity();
        for (int b = 0; b < bulletsPerTick; b++) {
            Vector dir = VectorUtil.randomSpread(look, spreadDeg);
            RayTraceResult wall = world.rayTraceBlocks(eye, dir, range, FluidCollisionMode.NEVER, true);
            double reach = wall != null ? wall.getHitPosition().distance(eye.toVector()) : range;
            for (LivingEntity victim : Hitbox.box(eye, dir, bulletWidth, bulletWidth, reach)
                    .exclude(self).excludeTeammates(self).pierce(false).get()) {
                hit(hero, victim).damage(damage).knockback(knockback).direction(dir).execute();
                reach = victim.getLocation().add(0, victim.getHeight() / 2, 0).distance(eye);
                world.spawnParticle(Particle.CRIT, victim.getLocation().add(0, 1, 0), 2, 0.2, 0.3, 0.2, 0.1);
            }
            // Tracer: sparse dashes along the round's path.
            for (double s = 1.5 + Math.random() * 1.5; s < reach; s += 3.0) {
                world.spawnParticle(Particle.CRIT, muzzle.clone().add(dir.clone().multiply(s)), 1, 0, 0, 0, 0);
            }
            if (wall != null && reach >= wall.getHitPosition().distance(eye.toVector()) - 0.1) {
                world.spawnParticle(Particle.SMOKE, wall.getHitPosition().toLocation(world), 1, 0.05, 0.05, 0.05, 0.01);
            }
        }
        world.spawnParticle(Particle.FLAME, muzzle, 1, 0.05, 0.05, 0.05, 0.02);
        if (activeTicks % 2 == 0) {
            fireSound.play(eye);
            // Spent casings out the side.
            Vector side = new Vector(-look.getZ(), 0, look.getX()).normalize().multiply(0.4);
            world.spawnParticle(Particle.WAX_ON, muzzle.clone().add(side), 1, 0.05, 0.05, 0.05, 0.05);
        }
    }

    @Override
    protected void onDeactivate(Hero hero) {
        Controller controller = hero.getController();
        hero.getAttributes().removeKnockbackTakenModifier(ROOT_KEY);
        if (controller != null) {
            hero.getAttributes().removeSpeedModifier(controller, ROOT_KEY);
            CosmeticManager.setHeldModel(hero, CosmeticManager.defaultHeldTexture(hero));
            if (controller.getEntity() != null) endSound.play(controller.getLocation());
        }
    }
}
