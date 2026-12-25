package me.stolyy.heroes.ability.kit.blud;

import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.ability.template.Hitscan;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.BeamDisplay;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

/**
 * Channeled hold-to-fire piercing hitscan beam ({@code type: bludstream}).
 * Drains energy per tick while right-click is held, slows movement, optionally pauses passive
 * energy regen, applies linear distance damage falloff and additive knockback, and starts its
 * release cooldown on every end condition (release, energy dry, form swap, death, or block).
 */
public class BludStream extends Hitscan {
    private final double energyPerTick;
    private final boolean additiveKnockback;
    private final boolean pauseRegen;
    private final double slowMultiplier;
    private final double falloffStart;
    private final double falloffEnd;
    private final double falloffMinMult;
    private final int loopSoundInterval;
    private final @Nullable BeamDisplay beam;

    private boolean channeling = false;
    private int ticksSinceSound = 0;

    public BludStream(ConfigurationSection config, HeroSkin skin) {
        this(config, skin, null);
    }

    public BludStream(ConfigurationSection config, HeroSkin skin, AbilityType explicitType) {
        super(config, skin, explicitType);
        this.energyPerTick = Configs.requireDouble(this.config, "energy_per_tick");
        this.additiveKnockback = Configs.requireBoolean(this.config, "additive_knockback");
        this.pauseRegen = Configs.requireBoolean(this.config, "pause_regen");
        this.slowMultiplier = Configs.requireDouble(this.config, "slow_multiplier");
        this.falloffStart = Configs.requireDouble(this.config, "falloff_start");
        this.falloffEnd = Configs.requireDouble(this.config, "falloff_end");
        this.falloffMinMult = Configs.requireDouble(this.config, "falloff_min_mult");
        this.loopSoundInterval = Configs.requireInt(this.config, "loop_sound_interval");
        this.beam = trailVisual.hasItemDisplay() ? new BeamDisplay(trailVisual, trailSpacing) : null;
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !channeling && hero.getEnergy().getCurrentEnergy() >= energyPerTick;
    }

    @Override
    protected ShotParams shotParamsFor(Hero hero) {
        // Loop sound is driven on loopSoundInterval in fireBeamTick rather than every 20 Hz tick.
        return new ShotParams(null, null, 0.0, SoundEffect.NONE, trailVisual, hitVisual);
    }

    @Override
    public void perform(Hero hero) {
        if (!hero.getEnergy().tryConsume(hero.getController(), (float) energyPerTick)) {
            resolveCooldown(hero);
            return;
        }
        channeling = true;
        ticksSinceSound = 0;
        persistentHitHistory.clear();
        playActivationSound(hero);
        hero.getAttributes().addSpeedMultiplier(hero.getController(), this, slowMultiplier);
        if (pauseRegen) {
            hero.getEnergy().blockRegen(this);
        }
        fireBeamTick(hero);
    }

    @Override
    protected void onRangedTick(Hero hero) {
        if (!channeling) return;

        if (!hero.getController().isUseHeld()
                || hero.isRespawning()
                || hero.isEliminated()
                || hero.status().blocks(StatusEffects.Restriction.ABILITIES)
                || !hero.getEnergy().tryConsume(hero.getController(), (float) energyPerTick)) {
            stopChanneling(hero);
            return;
        }

        fireBeamTick(hero);
    }

    private void fireBeamTick(Hero hero) {
        if (!PracticeManager.isWithinPracticeBounds(hero, getStartLocation(hero))) {
            clearBeam();
            return;
        }
        if (loopSoundInterval > 0 && ticksSinceSound % loopSoundInterval == 0) {
            fireSound.play(hero.getController().getLocation(), hero.getController());
        }
        ticksSinceSound++;
        fireSingleShot(hero);
    }

    @Override
    protected void applyInteraction(Hero attacker, LivingEntity victim, Location hitLoc) {
        double mult = damageFalloffMult(lastHitDistance);
        hit(attacker, victim)
                .damage(damage * mult)
                .knockback(knockback)
                .direction(currentDirection)
                .accumulate(additiveKnockback)
                .execute();
    }

    private double damageFalloffMult(double dist) {
        if (falloffEnd <= falloffStart || dist <= falloffStart) return 1.0;
        if (dist >= falloffEnd) return falloffMinMult;
        double t = (dist - falloffStart) / (falloffEnd - falloffStart);
        return 1.0 + (falloffMinMult - 1.0) * t;
    }

    @Override
    protected void displayTrail(Hero hero, Location start, Vector direction, double distance) {
        if (beam != null) {
            beam.update(start, direction, distance, hero.getSkin().getId());
        } else {
            super.displayTrail(hero, start, direction, distance);
        }
    }

    private void clearBeam() {
        if (beam != null) beam.clear();
    }

    public void stopChanneling(Hero hero) {
        if (!channeling) return;
        channeling = false;
        ticksSinceSound = 0;
        clearBeam();
        if (hero.getController() != null) {
            hero.getAttributes().removeSpeedModifier(hero.getController(), this);
        }
        if (pauseRegen) {
            hero.getEnergy().unblockRegen(this);
        }
        resolveCooldown(hero);
    }

    @Override
    public void onFormDeselected(Hero hero) {
        stopChanneling(hero);
    }

    @Override
    public void onDeath(Hero hero) {
        stopChanneling(hero);
        super.onDeath(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        stopChanneling(hero);
        super.onOwnerLost(hero);
    }
}
