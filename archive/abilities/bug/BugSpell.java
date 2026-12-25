package me.stolyy.heroes.ability.kit.bug;

import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.ability.template.Cone;
import me.stolyy.heroes.ability.template.Dash;
import me.stolyy.heroes.ability.template.ProteanAbility;
import me.stolyy.heroes.ability.template.Shockwave;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Bug's {@code AIM_PITCH} secondary ({@code forms.up}, {@code forms.neutral}, {@code forms.down}).
 * {@code neutral} builds from the registry via {@link ProteanAbility#createForm}; {@code up} uses
 * {@link UpSpell} for its chain of pulses and {@code down} uses {@link DownSpell} for its
 * straight-down dive and landing shockwave.
 */
public class BugSpell extends ProteanAbility {

    public BugSpell(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
    }

    @Override
    protected BaseAbility createForm(String key, ConfigurationSection section, HeroSkin skin) {
        if ("down".equals(key)) {
            return new DownSpell(section, skin, getType());
        }
        if ("up".equals(key)) {
            return new UpSpell(section, skin, getType());
        }
        return super.createForm(key, section, skin);
    }

    /**
     * Howling Wraiths: the cone comes out {@code pulses} times, {@code pulse_interval_ticks} apart,
     * each with its own visuals and its own hit on every enemy inside. Every pulse but the last sets
     * the victim's velocity to {@code chain_knockback} along the aim, whatever they were doing, so
     * they are still inside for the next one; the last pulse is a normal hit for {@code knockback}.
     * Each pulse follows his current aim unless {@code fire_from_press} pins the cone to the press.
     */
    private static class UpSpell extends Cone {
        private final int pulses;
        private final int pulseIntervalTicks;
        private final double chainKnockback;

        private int pulsesLeft;
        private int ticksToNextPulse;

        public UpSpell(ConfigurationSection config, HeroSkin skin, AbilityType type) {
            super(config, skin, type);
            this.pulses = Configs.requireInt(this.config, "pulses");
            this.pulseIntervalTicks = Configs.requireInt(this.config, "pulse_interval_ticks");
            this.chainKnockback = Configs.requireDouble(this.config, "chain_knockback");
            if (pulses < 1) {
                throw new IllegalStateException("Bug up spell pulses must be >= 1, got " + pulses);
            }
            if (pulseIntervalTicks < 1) {
                throw new IllegalStateException("Bug up spell pulse_interval_ticks must be >= 1, got " + pulseIntervalTicks);
            }
        }

        @Override
        public void perform(Hero hero) {
            // Set before the pulse fires: applyInteraction reads it to know whether more follow.
            pulsesLeft = pulses - 1;
            ticksToNextPulse = pulseIntervalTicks;
            super.perform(hero);
        }

        @Override
        protected void onConeTick(Hero hero) {
            if (pulsesLeft <= 0) return;
            if (hero.isRespawning() || hero.isEliminated()
                    || hero.status().blocks(StatusEffects.Restriction.ABILITIES)) {
                pulsesLeft = 0;
                return;
            }
            if (--ticksToNextPulse > 0) return;
            pulsesLeft--;
            ticksToNextPulse = pulseIntervalTicks;
            super.perform(hero);
        }

        @Override
        protected void applyInteraction(Hero hero, LivingEntity victim, Vector direction) {
            Interactions.InteractionBuilder hit = hit(hero, victim)
                    .damage(calcDamage(hero, victim))
                    .direction(direction);
            if (pulsesLeft > 0) {
                hit.knockback(chainKnockback).staticKnockback();
            } else {
                hit.knockback(calcKnockback(hero, victim));
            }
            if (hit.execute()) applyHitStatus(hero, victim);
        }

        @Override
        public void onDeath(Hero hero) {
            super.onDeath(hero);
            pulsesLeft = 0;
        }
    }

    private static class DownSpell extends Dash {
        private final Shockwave landingShockwave;
        private final Map<UUID, Long> sharedHitHistory = new HashMap<>();
        private boolean landed = false;

        public DownSpell(ConfigurationSection config, HeroSkin skin, AbilityType type) {
            super(config, skin, type);
            this.landingShockwave = new Shockwave(Configs.requireSection(this.config, "shockwave"), skin, type);
            this.landingShockwave.inheritNameIfDefault(getName());
        }

        @Override
        protected Map<UUID, Long> sharedHitHistory() {
            return sharedHitHistory;
        }

        /** The dive goes straight down, whatever angle he was looking at to pick it. */
        @Override
        protected Vector dashDirection(Hero hero) {
            return new Vector(0, -1, 0);
        }

        @Override
        public void perform(Hero hero) {
            sharedHitHistory.clear();
            landed = false;
            super.perform(hero);
        }

        @Override
        protected boolean shouldEndDash(Hero hero) {
            LivingEntity entity = hero.getController().getEntity();
            if (entity == null) return true;
            // Straight down, so the dive is over the moment he is on the ground: cast while standing,
            // it lands at once and goes straight to the shockwave.
            if (WallDetection.isGrounded(entity)) {
                landed = true;
                return true;
            }
            return false;
        }

        @Override
        protected void onDashEnd(Hero hero) {
            if (landed) {
                landed = false;
                hero.getController().setVelocity(new Vector(0, 0, 0));
                landingShockwave.perform(hero, sharedHitHistory);
            }
        }

        @Override
        public void onDeath(Hero hero) {
            super.onDeath(hero);
            landed = false;
        }

        @Override public void addDamageMultiplier(Object key, double mult) {
            super.addDamageMultiplier(key, mult);
            landingShockwave.addDamageMultiplier(key, mult);
        }
        @Override public void addDamageFlat(Object key, double delta) {
            super.addDamageFlat(key, delta);
            landingShockwave.addDamageFlat(key, delta);
        }
        @Override public void removeDamageModifier(Object key) {
            super.removeDamageModifier(key);
            landingShockwave.removeDamageModifier(key);
        }
        @Override public void addKnockbackMultiplier(Object key, double mult) {
            super.addKnockbackMultiplier(key, mult);
            landingShockwave.addKnockbackMultiplier(key, mult);
        }
        @Override public void addKnockbackFlat(Object key, double delta) {
            super.addKnockbackFlat(key, delta);
            landingShockwave.addKnockbackFlat(key, delta);
        }
        @Override public void removeKnockbackModifier(Object key) {
            super.removeKnockbackModifier(key);
            landingShockwave.removeKnockbackModifier(key);
        }
        @Override public void addRadiusMultiplier(Object key, double mult) {
            super.addRadiusMultiplier(key, mult);
            landingShockwave.addRadiusMultiplier(key, mult);
        }
        @Override public void addRadiusFlat(Object key, double delta) {
            super.addRadiusFlat(key, delta);
            landingShockwave.addRadiusFlat(key, delta);
        }
        @Override public void removeRadiusModifier(Object key) {
            super.removeRadiusModifier(key);
            landingShockwave.removeRadiusModifier(key);
        }
    }
}
