package me.stolyy.heroes.ability.kit.deadpool;

import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Chimichanga Rain (Deadpool's ult with the chimichanga in the bag). For {@code active_duration} chimichangas drop
 * somewhere within {@code spread_radius} of him - at most {@code max_falling} in the air at once (a new one as soon
 * as one lands, no sooner than {@code drop_interval} apart), so he can pick one and go for it. A circle
 * ({@code catch_radius}) shows on the ground where it'll land, filling in as it falls, and {@code fall_time} later
 * it lands. Deadpool standing in the circle catches it: +{@code heal} HP. Enemies standing in it get bonked
 * ({@code damage}/{@code knockback}, popped up by {@code vertical_knockback}). Everyone sees the circles - so the
 * healing is out in the open, and enemies can stand in his way. Chimichangas already falling still land after it ends.
 */
public class ChimichangaRain extends ActiveAbility implements DeadpoolUlt.Picked {
    private static final Particle.DustOptions RIM = new Particle.DustOptions(Color.fromRGB(242, 169, 59), 1.3f);
    private static final Particle.DustOptions FILL = new Particle.DustOptions(Color.fromRGB(205, 70, 30), 1.0f);
    private static final TextColor GOLD = TextColor.color(0xF2A93B);

    private final int dropTicks, fallTicks, maxFalling;
    private final double spread, catchRadius, heal, dropHeight, verticalKnockback;
    private final float scale;
    private final SoundEffect landSound, catchSound;
    private final List<Drop> drops = new ArrayList<>();
    private int activeAge, lastDropAge;

    public ChimichangaRain(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.dropTicks = Math.max(1, (int) Math.round(Configs.requireDouble(this.config, "drop_interval") * 20));
        this.fallTicks = Math.max(1, (int) Math.round(Configs.requireDouble(this.config, "fall_time") * 20));
        this.maxFalling = Math.max(1, Configs.requireInt(this.config, "max_falling"));
        this.spread = Configs.requireDouble(this.config, "spread_radius");
        this.catchRadius = Configs.requireDouble(this.config, "catch_radius");
        this.heal = Configs.requireDouble(this.config, "heal");
        this.dropHeight = Configs.requireDouble(this.config, "drop_height");
        this.verticalKnockback = Configs.requireDouble(this.config, "vertical_knockback");
        this.scale = (float) Configs.requireDouble(this.config, "scale");
        this.landSound = SoundEffect.optional(this.config, "visuals.land_sound");
        this.catchSound = SoundEffect.optional(this.config, "visuals.catch_sound");
    }

    @Override
    public long ultLengthMs() {
        return windupMs + activeDuration;
    }

    @Override
    protected void onActivate(Hero hero) {
        activeAge = 0;
        lastDropAge = -dropTicks; // the first one drops right away
        Controller c = hero.getController();
        if (c != null) c.sendActionBar(Component.text("Chimichangas incoming - stand under the circles!", GOLD));
    }

    /** A new one drops when fewer than {@code max_falling} are in the air, at most every {@code drop_interval}. */
    @Override
    protected void onActiveTick(Hero hero) {
        activeAge++;
        if (activeAge - lastDropAge < dropTicks || drops.size() >= maxFalling) return;
        Controller c = hero.getController();
        LivingEntity self = c != null ? c.getEntity() : null;
        if (self == null || hero.isRespawning()) return;
        Location spot = pickSpot(self);
        if (spot == null) return;
        drops.add(new Drop(spot));
        lastDropAge = activeAge;
    }

    /** Falling chimichangas land even after the rain's over. */
    @Override
    protected void onAlwaysTick(Hero hero) {
        drops.removeIf(d -> d.tick(hero));
    }

    @Override
    protected void onDeactivate(Hero hero) {}

    @Override
    protected void onActiveOwnerLost(Hero hero) {
        for (Drop d : drops) d.remove();
        drops.clear();
    }

    @Override
    public boolean isIndependent() {
        return !drops.isEmpty();
    }

    /** Somewhere on solid ground near him (not over the void, not on a roof way above him). */
    private @Nullable Location pickSpot(LivingEntity self) {
        Location base = self.getLocation();
        World world = base.getWorld();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int i = 0; i < 8; i++) {
            double a = r.nextDouble(Math.PI * 2), d = Math.sqrt(r.nextDouble()) * spread;
            Location top = base.clone().add(Math.cos(a) * d, 10, Math.sin(a) * d);
            RayTraceResult hit = world.rayTraceBlocks(top, new Vector(0, -1, 0), 30, FluidCollisionMode.NEVER, true,
                    b -> b.getType() != Material.BARRIER && b.getType() != Material.LIGHT);
            if (hit == null || hit.getHitBlock() == null) continue; // over the void
            Location ground = hit.getHitPosition().toLocation(world).add(0, 0.05, 0);
            if (Math.abs(ground.getY() - base.getY()) > 8) continue;
            return ground;
        }
        return null;
    }

    private boolean inCircle(Location target, LivingEntity e) {
        Location at = e.getLocation();
        double dx = at.getX() - target.getX(), dz = at.getZ() - target.getZ();
        double dy = at.getY() - target.getY();
        double reach = catchRadius + e.getWidth() * 0.5;
        return dx * dx + dz * dz <= reach * reach && dy > -1.0 && dy < 2.5;
    }

    private static void ring(World w, Location center, double radius, int points, Particle.DustOptions dust) {
        if (radius < 0.1) return;
        for (int i = 0; i < points; i++) {
            double a = Math.PI * 2 * i / points;
            w.spawnParticle(Particle.DUST, center.clone().add(Math.cos(a) * radius, 0.1, Math.sin(a) * radius),
                    1, 0, 0, 0, 0, dust, true);
        }
    }

    /** One chimichanga on its way down, and the circle where it'll land. */
    private final class Drop {
        private final Location target;
        private final ItemDisplay display;
        private int age;
        private float spin;

        Drop(Location target) {
            this.target = target;
            this.display = ItemDisplayBuilder.create(target.clone().add(0, dropHeight, 0))
                    .item(new ItemStack(Material.BREAD))
                    .scale(scale)
                    .teleportDuration(1)
                    .interpolationDuration(1)
                    .spawn();
        }

        /** True once it's landed. */
        boolean tick(Hero hero) {
            age++;
            World w = target.getWorld();
            double t = Math.min(1.0, age / (double) fallTicks);
            if (age % 2 == 0) {
                ring(w, target, catchRadius, 22, RIM);
                ring(w, target, catchRadius * t, 12, FILL); // fills in as it gets close
            }
            if (display.isValid()) {
                display.teleport(AbstractDisplayBuilder.canonical(target.clone().add(0, dropHeight * (1 - t * t), 0)));
                spin += 0.4f;
                AbstractDisplayBuilder.spin(display, spin);
            }
            if (age < fallTicks) return false;
            land(hero, w);
            remove();
            return true;
        }

        private void land(Hero hero, World w) {
            Location at = target.clone().add(0, 0.3, 0);
            w.spawnParticle(Particle.ITEM, at, 14, 0.3, 0.1, 0.3, 0.08, new ItemStack(Material.BREAD));
            landSound.play(at);
            Controller c = hero.getController();
            LivingEntity self = c != null ? c.getEntity() : null;
            if (self != null && !hero.isRespawning() && !self.isDead() && inCircle(target, self)) {
                AttributeInstance max = self.getAttribute(Attribute.MAX_HEALTH);
                double cap = max != null ? max.getValue() : self.getHealth();
                self.setHealth(Math.min(cap, self.getHealth() + heal));
                catchSound.play(self.getLocation(), c);
                w.spawnParticle(Particle.HEART, self.getLocation().add(0, 2.0, 0), 2, 0.3, 0.1, 0.3, 0);
                c.sendActionBar(Component.text("Caught one! +" + (heal % 1 == 0 ? String.valueOf((int) heal) : String.valueOf(heal)) + " HP", GOLD));
            }
            if (self == null) return;
            for (LivingEntity victim : Hitbox.sphere(target.clone().add(0, 0.9, 0), catchRadius + 1.0)
                    .exclude(self).excludeTeammates(self).get()) {
                if (!inCircle(target, victim)) continue;
                hit(hero, victim).damage(damage).knockback(knockback).verticalKnockback(verticalKnockback)
                        .fromLocation(target).execute();
                w.spawnParticle(Particle.CRIT, victim.getEyeLocation(), 6, 0.2, 0.2, 0.2, 0.1);
            }
        }

        void remove() {
            if (display.isValid()) display.remove();
        }
    }
}
