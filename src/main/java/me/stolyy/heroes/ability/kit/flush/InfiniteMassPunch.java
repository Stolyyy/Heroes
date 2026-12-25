package me.stolyy.heroes.ability.kit.flush;

import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Infinite Mass Punch (SMASH).
 * <ol>
 *   <li><b>Run</b> ({@code active_duration}): {@code speed_multiplier} speed while every block
 *       travelled is counted, with a few running afterimages along the way. While he's really running
 *       (at least {@code zap_min_speed}), lightning arcs off him into every enemy within {@code zap_radius}
 *       ({@code zap_damage} / {@code zap_knockback}, each enemy at most once per {@code zap_interval}) - so the
 *       run is a choice between racking up blocks and staying close enough to zap people.</li>
 *   <li><b>Punch window</b> ({@code armed_duration}): you keep {@code armed_speed_multiplier}
 *       speed and your next jab is the Infinite Mass Punch - {@code punch_range} reach and a
 *       {@code punch_radius} wide hitbox, hitting everyone in it for
 *       {@code base_* + *_per_block x blocks} damage/knockback (capped at {@code max_*}).</li>
 * </ol>
 * The jab hook lives in {@link FlushListener}. With {@code consume_on_whiff: false} a swing that
 * hits nobody keeps the punch armed until the window closes.
 */
public class InfiniteMassPunch extends ActiveAbility {
    private static final Object ARMED_SPEED = new Object();

    private final double speedMultiplier;
    private final long armedMs;
    private final double armedSpeedMultiplier;
    private final double maxBlocksPerTick;
    private final double baseDamage, damagePerBlock, maxDamage;
    private final double baseKnockback, knockbackPerBlock, maxKnockback;
    private final double punchRange, punchRadius;
    private final boolean consumeOnWhiff;
    private final SoundEffect readySound, impactSound, whiffSound;
    private final int afterimageInterval;
    private final int afterimageLifetime;
    private final double afterimageMinSpacing;

    // Zaps during the run
    private static final Particle.DustOptions ZAP = new Particle.DustOptions(Color.fromRGB(255, 220, 60), 0.8f);
    private static final Particle.DustOptions ZAP_RED = new Particle.DustOptions(Color.fromRGB(230, 40, 30), 0.6f);
    private final double zapRadius, zapDamage, zapKnockback, zapMinSpeed;
    private final long zapIntervalMs;
    private final SoundEffect zapSound;
    private final Map<UUID, Long> lastZap = new HashMap<>();
    private boolean zapping;

    private double blocks;
    private Location last;
    private boolean armed;
    private long armedUntil;
    private Location lastAfterimage;
    private int sinceAfterimage;
    private boolean mirrored;
    private int age;

    public InfiniteMassPunch(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.speedMultiplier = Configs.requireDouble(this.config, "speed_multiplier");
        this.armedMs = (long) (Configs.requireDouble(this.config, "armed_duration") * 1000);
        this.armedSpeedMultiplier = Configs.requireDouble(this.config, "armed_speed_multiplier");
        this.maxBlocksPerTick = Configs.requireDouble(this.config, "max_blocks_per_tick");
        this.baseDamage = Configs.requireDouble(this.config, "base_damage");
        this.damagePerBlock = Configs.requireDouble(this.config, "damage_per_block");
        this.maxDamage = Configs.requireDouble(this.config, "max_damage");
        this.baseKnockback = Configs.requireDouble(this.config, "base_knockback");
        this.knockbackPerBlock = Configs.requireDouble(this.config, "knockback_per_block");
        this.maxKnockback = Configs.requireDouble(this.config, "max_knockback");
        this.punchRange = Configs.requireDouble(this.config, "punch_range");
        this.punchRadius = Configs.requireDouble(this.config, "punch_radius");
        this.consumeOnWhiff = Configs.requireBoolean(this.config, "consume_on_whiff");
        this.readySound = SoundEffect.optional(this.config, "visuals.ready_sound");
        this.impactSound = SoundEffect.optional(this.config, "visuals.impact_sound");
        this.whiffSound = SoundEffect.optional(this.config, "visuals.whiff_sound");
        int count = Configs.requireInt(this.config, "afterimage_count");
        this.afterimageInterval = count > 0 ? Math.max(1, (int) (activeDuration / 50 / count)) : Integer.MAX_VALUE;
        this.afterimageLifetime = Configs.requireInt(this.config, "afterimage_lifetime_ticks");
        this.afterimageMinSpacing = Configs.requireDouble(this.config, "afterimage_min_spacing");
        this.zapRadius = Configs.requireDouble(this.config, "zap_radius");
        this.zapDamage = Configs.requireDouble(this.config, "zap_damage");
        this.zapKnockback = Configs.requireDouble(this.config, "zap_knockback");
        this.zapMinSpeed = Configs.requireDouble(this.config, "zap_min_speed");
        this.zapIntervalMs = (long) (Configs.requireDouble(this.config, "zap_interval") * 1000);
        this.zapSound = SoundEffect.optional(this.config, "visuals.zap_sound");
    }

    /** True while a run zap is landing (Speed Force doesn't spend on those). */
    public boolean isZapping() {
        return zapping;
    }

    // --- Run phase ----------------------------------------------------------------------------

    @Override
    protected void onActivate(Hero hero) {
        Controller controller = hero.getController();
        disarm(hero);
        blocks = 0;
        lastZap.clear();
        last = controller.getLocation();
        lastAfterimage = last.clone();
        sinceAfterimage = afterimageInterval / 2; // first afterimage comes quickly
        hero.getAttributes().addSpeedMultiplier(controller, this, speedMultiplier);
    }

    @Override
    protected void onActiveTick(Hero hero) {
        Controller controller = hero.getController();
        Location now = controller.getLocation();
        double moved = 0;
        if (last != null && now.getWorld().equals(last.getWorld())) {
            moved = now.distance(last);
            if (moved <= maxBlocksPerTick) blocks += moved; // ignore teleports/respawns
            else moved = 0;
        }
        last = now;
        if (moved >= zapMinSpeed) zapNearby(hero, controller);

        // A few running afterimages along the path - spaced out, and only while actually moving.
        if (++sinceAfterimage >= afterimageInterval
                && (!now.getWorld().equals(lastAfterimage.getWorld())
                    || now.distance(lastAfterimage) >= afterimageMinSpacing)) {
            Afterimage.spawn(hero, afterimageLifetime, mirrored);
            mirrored = !mirrored;
            sinceAfterimage = 0;
            lastAfterimage = now.clone();
        }

        controller.sendActionBar(Component.text("Infinite Mass Punch: " + (int) blocks + " blocks",
                NamedTextColor.GOLD));
    }

    /** Lightning arcs off him into everyone close enough (each enemy at most once per zap_interval). */
    private void zapNearby(Hero hero, Controller controller) {
        LivingEntity self = controller.getEntity();
        Location from = controller.getLocation().add(0, 1.0, 0);
        long now = System.currentTimeMillis();
        for (LivingEntity victim : Hitbox.sphere(from, zapRadius).exclude(self).excludeTeammates(self).get()) {
            Long lastAt = lastZap.get(victim.getUniqueId());
            if (lastAt != null && now - lastAt < zapIntervalMs) continue;
            lastZap.put(victim.getUniqueId(), now);
            zapping = true;
            try {
                hit(hero, victim).damage(zapDamage).knockback(zapKnockback).fromLocation(controller.getLocation()).execute();
            } finally {
                zapping = false;
            }
            Location to = victim.getLocation().add(0, victim.getHeight() * 0.5, 0);
            arc(from, to);
            zapSound.play(to, controller);
        }
    }

    /** A jagged bolt between two points. */
    private static void arc(Location from, Location to) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        Vector span = to.toVector().subtract(from.toVector());
        int steps = Math.max(4, (int) Math.ceil(span.length() / 0.4));
        Location prev = from.clone();
        for (int i = 1; i <= steps; i++) {
            Location p = from.clone().add(span.clone().multiply(i / (double) steps));
            if (i < steps) p.add(rng.nextDouble(-0.25, 0.25), rng.nextDouble(-0.25, 0.25), rng.nextDouble(-0.25, 0.25));
            Vector seg = p.toVector().subtract(prev.toVector());
            for (double t = 0; t < 1.0; t += 0.34) {
                Location q = prev.clone().add(seg.clone().multiply(t));
                from.getWorld().spawnParticle(Particle.DUST, q, 1, 0, 0, 0, 0, rng.nextInt(4) == 0 ? ZAP_RED : ZAP);
            }
            prev = p;
        }
        to.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, to, 10, 0.25, 0.35, 0.25, 0.2);
    }

    /** Run finished: open the punch window. */
    @Override
    protected void onActiveExpired(Hero hero) {
        Controller controller = hero.getController();
        armed = true;
        armedUntil = System.currentTimeMillis() + armedMs;
        hero.getAttributes().addSpeedMultiplier(controller, ARMED_SPEED, armedSpeedMultiplier);
        readySound.play(controller.getLocation(), controller);
        controller.sendTitle(Component.text("INFINITE MASS PUNCH", NamedTextColor.GOLD),
                Component.text("Jab now! (" + (int) blocks + " blocks)", NamedTextColor.YELLOW), 0, 25, 8);
    }

    @Override
    protected void onDeactivate(Hero hero) {
        hero.getAttributes().removeSpeedModifier(hero.getController(), this);
        last = null;
    }

    // --- Punch window -------------------------------------------------------------------------

    @Override
    protected void onAlwaysTick(Hero hero) {
        if (!armed) return;
        long left = armedUntil - System.currentTimeMillis();
        if (left <= 0) {
            disarm(hero);
            return;
        }
        Controller controller = hero.getController();
        controller.sendActionBar(Component.text("MASS PUNCH READY - jab! (" + String.format("%.1f", left / 1000.0) + "s)",
                NamedTextColor.GOLD));
        if (++age % 2 == 0) {
            Location at = controller.getLocation().add(0, 1.0, 0);
            at.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, at, 4, 0.4, 0.6, 0.4, 0.05);
        }
    }

    /**
     * The Infinite Mass Punch itself, thrown in place of a jab. {@code clientTarget} is the enemy
     * the client clicked on (if any); everyone in the wide punch box is hit too.
     */
    void throwPunch(Hero hero, @Nullable LivingEntity clientTarget) {
        Controller controller = hero.getController();
        LivingEntity self = controller.getEntity();
        Location eye = controller.getEyeLocation();
        Vector dir = eye.getDirection().normalize();

        Set<LivingEntity> victims = new LinkedHashSet<>();
        if (clientTarget != null) victims.add(clientTarget);
        victims.addAll(Hitbox.box(eye, dir, punchRadius * 2, punchRadius * 2, punchRange)
                .exclude(self).excludeTeammates(self).checkWalls(true).pierce(true).get());

        if (victims.isEmpty()) {
            whiffSound.play(eye, controller);
            eye.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, eye.clone().add(dir.clone().multiply(2)), 12, 0.4, 0.4, 0.4, 0.2);
            if (consumeOnWhiff) disarm(hero);
            return;
        }

        double damage = Math.min(maxDamage, baseDamage + damagePerBlock * blocks);
        double knockback = Math.min(maxKnockback, baseKnockback + knockbackPerBlock * blocks);
        for (LivingEntity victim : victims) {
            hit(hero, victim).damage(damage).knockback(knockback).direction(dir).execute();
            Location at = victim.getLocation().add(0, 1, 0);
            at.getWorld().spawnParticle(Particle.EXPLOSION, at, 2, 0.3, 0.3, 0.3, 0);
            at.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, at, 40, 0.6, 0.6, 0.6, 0.4);
        }
        impactSound.play(eye);
        disarm(hero);
    }

    private void disarm(Hero hero) {
        if (!armed) return;
        armed = false;
        hero.getAttributes().removeSpeedModifier(hero.getController(), ARMED_SPEED);
    }

    @Override
    protected void onActiveDeath(Hero hero) {
        disarm(hero);
    }

    @Override
    protected void onActiveOwnerLost(Hero hero) {
        armed = false;
    }

    @Override
    public String getActiveStatusText() {
        if (armed) return "Mass Punch ready (" + (int) blocks + " blocks)";
        return null;
    }

    public boolean isArmed() { return armed; }
}
