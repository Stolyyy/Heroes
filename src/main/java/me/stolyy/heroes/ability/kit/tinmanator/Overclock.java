package me.stolyy.heroes.ability.kit.tinmanator;

import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.Game;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.ParticleBuilder;
import me.stolyy.heroes.vfx.effect.SoundBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

/**
 * Overclock (SMASH). Declarative {@code modifiers:} on {@link ActiveAbility} grant knockback and
 * damage reduction while active and the motorcycle burns {@code fuel_mult} of its usual fuel.
 * When {@code active_duration} expires while alive, the power cell blows out in a wall-checked
 * sphere, damages Tinmanator (never below 1 HP), and leaves him sluggish for {@code after_time}.
 */
public class Overclock extends ActiveAbility {
    private static final long WARN_WINDOW_MS = 2000L;

    private static final ParticleBuilder ACTIVATE_FLASH = ParticleBuilder.of(Particle.FLASH)
            .count(1).color(Color.fromRGB(255, 80, 30));
    private static final ParticleBuilder ACTIVATE_SPARKS = ParticleBuilder.of(Particle.ELECTRIC_SPARK)
            .count(30).offset(0.4, 0.6, 0.4).extra(0.3);
    private static final ParticleBuilder STEAM = ParticleBuilder.of(Particle.CLOUD)
            .count(1).offset(0.25, 0.3, 0.25).extra(0.02);
    private static final ParticleBuilder HOT_SPARKS = ParticleBuilder.of(Particle.ELECTRIC_SPARK)
            .count(2).offset(0.3, 0.5, 0.3).extra(0.1);
    private static final ParticleBuilder HEAT_CORE = ParticleBuilder.of(Particle.DUST)
            .count(1).offset(0.15, 0.2, 0.15).color(Color.fromRGB(255, 60, 20), 1.1f);
    private static final ParticleBuilder WARN_FLAME = ParticleBuilder.of(Particle.FLAME)
            .count(2).offset(0.25, 0.4, 0.25).extra(0.02);
    private static final ParticleBuilder BLAST_EMITTER = ParticleBuilder.of(Particle.EXPLOSION_EMITTER).count(1);
    private static final ParticleBuilder BLAST_FLAME = ParticleBuilder.of(Particle.FLAME)
            .count(60).offset(1.2, 0.8, 1.2).extra(0.14);
    private static final ParticleBuilder BLAST_SMOKE = ParticleBuilder.of(Particle.LARGE_SMOKE)
            .count(35).offset(1.2, 0.8, 1.2).extra(0.05);
    private static final ParticleBuilder BLAST_SPARKS = ParticleBuilder.of(Particle.ELECTRIC_SPARK)
            .count(40).offset(1.0, 0.8, 1.0).extra(0.4);

    private final Object slowKey = new Object();
    private final double selfDamage, blastRadius, verticalKnockback, afterSpeedMult;
    private final float fuelMult;
    private final int afterTicks;
    private final SoundEffect humSound, blastSound;

    private int activeTicks;
    private int sluggish = -1; // ticks left of the after-slow (-1 = none)

    public Overclock(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        rejectLegacyKey("knockback_taken_mult", "'modifiers:' (KNOCKBACK_TAKEN mult)");
        rejectLegacyKey("damage_taken_mult", "'modifiers:' (DAMAGE_TAKEN mult)");
        this.fuelMult = (float) Configs.requireDouble(this.config, "fuel_mult");
        this.selfDamage = Configs.requireDouble(this.config, "self_damage");
        this.blastRadius = Configs.requireDouble(this.config, "blast_radius");
        this.verticalKnockback = Configs.requireDouble(this.config, "vertical_knockback");
        this.afterSpeedMult = Configs.requireDouble(this.config, "after_speed_mult");
        this.afterTicks = (int) Math.round(Configs.requireDouble(this.config, "after_time") * 20);
        this.humSound = SoundEffect.optional(this.config, "visuals.hum_sound");
        this.blastSound = SoundEffect.optional(this.config, "visuals.blast_sound");
    }

    @Override
    protected void onActivate(Hero hero) {
        activeTicks = 0;
        endSlow(hero);
        hero.findAbility(Motorcycle.class).ifPresent(m -> m.setDrainMultiplier(fuelMult));
        Location at = hero.getController().getLocation().add(0, 1, 0);
        ACTIVATE_FLASH.spawn(at);
        ACTIVATE_SPARKS.spawn(at);
    }

    @Override
    protected void onActiveTick(Hero hero) {
        activeTicks++;
        Controller c = hero.getController();
        if (c == null) return;
        Location body = c.getLocation().add(0, 1.1, 0);
        if (activeTicks % 2 == 0) STEAM.spawn(body.clone().add(0, 0.6, 0));
        if (activeTicks % 3 == 0) HOT_SPARKS.spawn(body);
        HEAT_CORE.spawn(body);
        if (activeTicks % 20 == 0) humSound.play(c.getLocation());

        long remainingMs = cooldown.getActiveTimeRemaining();
        if (remainingMs > 0 && remainingMs <= WARN_WINDOW_MS) {
            int every = remainingMs > 1000L ? 8 : remainingMs > 500L ? 4 : 2;
            if (activeTicks % every == 0) {
                float pitch = 1.2f + (float) ((WARN_WINDOW_MS - remainingMs) / (double) WARN_WINDOW_MS * 0.8);
                SoundBuilder.of(Sound.BLOCK_NOTE_BLOCK_PLING).volume(1.2f).pitch(pitch).playLocal(c.getLocation());
            }
            if (activeTicks % 2 == 0) WARN_FLAME.spawn(body);
        }
    }

    @Override
    protected void onActiveExpired(Hero hero) {
        Controller c = hero.getController();
        if (c == null || c.getEntity() == null) return;
        LivingEntity self = c.getEntity();
        Location center = c.getLocation().add(0, 1, 0);
        BLAST_EMITTER.spawn(center);
        BLAST_FLAME.spawn(center);
        BLAST_SMOKE.spawn(center);
        BLAST_SPARKS.spawn(center);
        blastSound.play(center);
        if (PracticeManager.isWithinPracticeBounds(hero, center)) {
            for (LivingEntity victim : Hitbox.sphere(center, blastRadius)
                    .exclude(self)
                    .excludeTeammates(self)
                    .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                    .checkWalls(true)
                    .pierce(true)
                    .get()) {
                hit(hero, victim).damage(damage).knockback(knockback).verticalKnockback(verticalKnockback)
                        .fromLocation(center).execute();
            }
        }
        if (selfDamage > 0 && self.getHealth() > 1.0) {
            self.setHealth(Math.max(1.0, self.getHealth() - selfDamage));
            if (self instanceof Player p) {
                Game game = GameManager.getPlayerGame(p);
                if (game != null) game.onHealthChanged(p);
            }
        }
        hero.getAttributes().addSpeedMultiplier(c, slowKey, afterSpeedMult);
        sluggish = afterTicks;
    }

    @Override
    protected void onDeactivate(Hero hero) {
        hero.findAbility(Motorcycle.class).ifPresent(m -> m.setDrainMultiplier(1f));
    }

    @Override
    protected void onAlwaysTick(Hero hero) {
        if (sluggish > 0 && --sluggish == 0) endSlow(hero);
    }

    @Override
    protected void onActiveDeath(Hero hero) {
        endSlow(hero);
    }

    @Override
    protected void onActiveOwnerLost(Hero hero) {
        endSlow(hero);
    }

    private void endSlow(Hero hero) {
        sluggish = -1;
        if (hero.getController() != null) hero.getAttributes().removeSpeedModifier(hero.getController(), slowKey);
    }
}
