package me.stolyy.heroes.ability.kit.bug;

import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.ability.template.Dash;
import me.stolyy.heroes.ability.template.ProteanAbility;
import me.stolyy.heroes.ability.template.Shockwave;
import me.stolyy.heroes.hero.Hero;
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
 * {@code up} and {@code neutral} build from the registry via {@link ProteanAbility#createForm};
 * {@code down} uses {@link DownSpell} for its landing shockwave.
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
        return super.createForm(key, section, skin);
    }

    private static class DownSpell extends Dash {
        private final Shockwave landingShockwave;
        private final Map<UUID, Long> sharedHitHistory = new HashMap<>();
        private boolean airborne = false;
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

        @Override
        public void perform(Hero hero) {
            sharedHitHistory.clear();
            airborne = false;
            landed = false;
            super.perform(hero);
        }

        @Override
        protected boolean shouldEndDash(Hero hero) {
            LivingEntity entity = hero.getController().getEntity();
            if (entity == null) return true;
            boolean grounded = WallDetection.isGrounded(entity);
            if (airborne && grounded) {
                landed = true;
                return true;
            }
            if (!grounded) airborne = true;
            return false;
        }

        @Override
        protected void onDashEnd(Hero hero) {
            if (landed) {
                landed = false;
                hero.getController().setVelocity(new Vector(0, 0, 0));
                landingShockwave.perform(hero, sharedHitHistory);
            }
            airborne = false;
        }

        @Override
        public void onDeath(Hero hero) {
            super.onDeath(hero);
            airborne = false;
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
