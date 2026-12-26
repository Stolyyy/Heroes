package me.stolyy.heroes.ability;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.template.Dash;
import me.stolyy.heroes.hero.Hero;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Shared hero stat modifier targets backed by keyed {@code ModifierStack}s, used by both
 * {@link me.stolyy.heroes.ability.template.ActiveAbility} ({@code modifiers:}) and Bug's charms.
 */
public enum StatTarget {
    SPEED {
        @Override
        public void apply(Hero hero, Object key, Op op, double value) {
            if (op == Op.MULT) hero.getAttributes().addSpeedMultiplier(hero.getController(), key, value);
            else hero.getAttributes().addSpeedFlat(hero.getController(), key, value);
        }

        @Override
        public void remove(Hero hero, Object key) {
            hero.getAttributes().removeSpeedModifier(hero.getController(), key);
        }
    },
    STEP_HEIGHT {
        @Override
        public void apply(Hero hero, Object key, Op op, double value) {
            if (op == Op.MULT) hero.getAttributes().addStepHeightMultiplier(hero.getController(), key, value);
            else hero.getAttributes().addStepHeightFlat(hero.getController(), key, value);
        }

        @Override
        public void remove(Hero hero, Object key) {
            hero.getAttributes().removeStepHeightModifier(hero.getController(), key);
        }
    },
    WEIGHT {
        @Override
        public void apply(Hero hero, Object key, Op op, double value) {
            if (op == Op.MULT) hero.getAttributes().addWeightMultiplier(key, value);
            else hero.getAttributes().addWeightFlat(key, value);
        }

        @Override
        public void remove(Hero hero, Object key) {
            hero.getAttributes().removeWeightModifier(key);
        }
    },
    DAMAGE_TAKEN {
        @Override
        public void apply(Hero hero, Object key, Op op, double value) {
            requireMult(this, op);
            hero.getAttributes().addDamageTakenMultiplier(key, value);
        }

        @Override
        public void remove(Hero hero, Object key) {
            hero.getAttributes().removeDamageTakenModifier(key);
        }
    },
    DAMAGE_DEALT {
        @Override
        public void apply(Hero hero, Object key, Op op, double value) {
            requireMult(this, op);
            hero.getAttributes().addDamageDealtMultiplier(key, value);
        }

        @Override
        public void remove(Hero hero, Object key) {
            hero.getAttributes().removeDamageDealtModifier(key);
        }
    },
    KNOCKBACK_TAKEN {
        @Override
        public void apply(Hero hero, Object key, Op op, double value) {
            requireMult(this, op);
            hero.getAttributes().addKnockbackTakenMultiplier(key, value);
        }

        @Override
        public void remove(Hero hero, Object key) {
            hero.getAttributes().removeKnockbackTakenModifier(key);
        }
    },
    JAB_COOLDOWN {
        @Override
        public void apply(Hero hero, Object key, Op op, double value) {
            if (op == Op.MULT) hero.getCombat().addCooldownMultiplier(key, value);
            else hero.getCombat().addCooldownFlat(key, value);
        }

        @Override
        public void remove(Hero hero, Object key) {
            hero.getCombat().removeCooldownModifier(key);
        }
    },
    JAB_DAMAGE {
        @Override
        public void apply(Hero hero, Object key, Op op, double value) {
            if (op == Op.MULT) hero.getCombat().addDamageMultiplier(key, value);
            else hero.getCombat().addDamageFlat(key, value);
        }

        @Override
        public void remove(Hero hero, Object key) {
            hero.getCombat().removeDamageModifier(key);
        }
    },
    JAB_RANGE {
        @Override
        public void apply(Hero hero, Object key, Op op, double value) {
            if (op == Op.MULT) hero.getCombat().addRangeMultiplier(key, value, hero.getController());
            else hero.getCombat().addRangeFlat(key, value, hero.getController());
        }

        @Override
        public void remove(Hero hero, Object key) {
            hero.getCombat().removeRangeModifier(key, hero.getController());
        }
    },
    JAB_RADIUS {
        @Override
        public void apply(Hero hero, Object key, Op op, double value) {
            if (op == Op.MULT) hero.getCombat().addRadiusMultiplier(key, value);
            else hero.getCombat().addRadiusFlat(key, value);
        }

        @Override
        public void remove(Hero hero, Object key) {
            hero.getCombat().removeRadiusModifier(key);
        }
    },
    JAB_KNOCKBACK {
        @Override
        public void apply(Hero hero, Object key, Op op, double value) {
            if (op == Op.MULT) hero.getCombat().addKnockbackMultiplier(key, value);
            else hero.getCombat().addKnockbackFlat(key, value);
        }

        @Override
        public void remove(Hero hero, Object key) {
            hero.getCombat().removeKnockbackModifier(key);
        }
    },
    PRIMARY_COOLDOWN {
        @Override
        public void apply(Hero hero, Object key, Op op, double value) {
            Ability primary = hero.getPrimaryAbility();
            if (primary == null) return;
            if (op == Op.MULT) primary.addCooldownMultiplier(key, value);
            else primary.addCooldownFlat(key, value);
        }

        @Override
        public void remove(Hero hero, Object key) {
            Ability primary = hero.getPrimaryAbility();
            if (primary != null) primary.removeCooldownModifier(key);
        }
    },
    /** The primary's ammo reload (CLIP) or regen (STOCK); does nothing to a primary without ammo. */
    PRIMARY_RELOAD {
        @Override
        public void apply(Hero hero, Object key, Op op, double value) {
            Ability primary = hero.getPrimaryAbility();
            if (primary == null || primary.getAmmo() == null) return;
            if (op == Op.MULT) primary.getAmmo().addRegenMultiplier(key, value);
            else primary.getAmmo().addRegenFlat(key, value);
        }

        @Override
        public void remove(Hero hero, Object key) {
            Ability primary = hero.getPrimaryAbility();
            if (primary != null && primary.getAmmo() != null) primary.getAmmo().removeRegenModifier(key);
        }
    },
    PRIMARY_DAMAGE {
        @Override
        public void apply(Hero hero, Object key, Op op, double value) {
            Ability primary = hero.getPrimaryAbility();
            if (primary == null) return;
            if (op == Op.MULT) primary.addDamageMultiplier(key, value);
            else primary.addDamageFlat(key, value);
        }

        @Override
        public void remove(Hero hero, Object key) {
            Ability primary = hero.getPrimaryAbility();
            if (primary != null) primary.removeDamageModifier(key);
        }
    },
    PRIMARY_KNOCKBACK {
        @Override
        public void apply(Hero hero, Object key, Op op, double value) {
            Ability primary = hero.getPrimaryAbility();
            if (primary == null) return;
            if (op == Op.MULT) primary.addKnockbackMultiplier(key, value);
            else primary.addKnockbackFlat(key, value);
        }

        @Override
        public void remove(Hero hero, Object key) {
            Ability primary = hero.getPrimaryAbility();
            if (primary != null) primary.removeKnockbackModifier(key);
        }
    },
    PRIMARY_DASH_SPEED {
        @Override
        public void apply(Hero hero, Object key, Op op, double value) {
            if (hero.getPrimaryAbility() instanceof Dash dash) {
                if (op == Op.MULT) dash.addSpeedMultiplier(key, value);
                else dash.addSpeedFlat(key, value);
            }
        }

        @Override
        public void remove(Hero hero, Object key) {
            if (hero.getPrimaryAbility() instanceof Dash dash) {
                dash.removeSpeedModifier(key);
            }
        }
    },
    SECONDARY_COOLDOWN {
        @Override
        public void apply(Hero hero, Object key, Op op, double value) {
            Ability secondary = hero.getSecondaryAbility();
            if (secondary == null) return;
            if (op == Op.MULT) secondary.addCooldownMultiplier(key, value);
            else secondary.addCooldownFlat(key, value);
        }

        @Override
        public void remove(Hero hero, Object key) {
            Ability secondary = hero.getSecondaryAbility();
            if (secondary != null) secondary.removeCooldownModifier(key);
        }
    },
    SECONDARY_DAMAGE {
        @Override
        public void apply(Hero hero, Object key, Op op, double value) {
            Ability secondary = hero.getSecondaryAbility();
            if (secondary == null) return;
            if (op == Op.MULT) secondary.addDamageMultiplier(key, value);
            else secondary.addDamageFlat(key, value);
        }

        @Override
        public void remove(Hero hero, Object key) {
            Ability secondary = hero.getSecondaryAbility();
            if (secondary != null) secondary.removeDamageModifier(key);
        }
    },
    SECONDARY_KNOCKBACK {
        @Override
        public void apply(Hero hero, Object key, Op op, double value) {
            Ability secondary = hero.getSecondaryAbility();
            if (secondary == null) return;
            if (op == Op.MULT) secondary.addKnockbackMultiplier(key, value);
            else secondary.addKnockbackFlat(key, value);
        }

        @Override
        public void remove(Hero hero, Object key) {
            Ability secondary = hero.getSecondaryAbility();
            if (secondary != null) secondary.removeKnockbackModifier(key);
        }
    },
    SECONDARY_RADIUS {
        @Override
        public void apply(Hero hero, Object key, Op op, double value) {
            Ability secondary = hero.getSecondaryAbility();
            if (secondary == null) return;
            if (op == Op.MULT) secondary.addRadiusMultiplier(key, value);
            else secondary.addRadiusFlat(key, value);
        }

        @Override
        public void remove(Hero hero, Object key) {
            Ability secondary = hero.getSecondaryAbility();
            if (secondary != null) secondary.removeRadiusModifier(key);
        }
    },
    SECONDARY_ENERGY_COST {
        @Override
        public void apply(Hero hero, Object key, Op op, double value) {
            Ability secondary = hero.getSecondaryAbility();
            if (secondary == null) return;
            if (op == Op.MULT) secondary.getCooldownObject().addEnergyCostMultiplier(key, value);
            else secondary.getCooldownObject().addEnergyCostFlat(key, value);
        }

        @Override
        public void remove(Hero hero, Object key) {
            Ability secondary = hero.getSecondaryAbility();
            if (secondary != null) secondary.getCooldownObject().removeEnergyCostModifier(key);
        }
    },
    /** Applies to every passive on the hero that has a non-zero energy cost. */
    PASSIVE_ENERGY_COST {
        @Override
        public void apply(Hero hero, Object key, Op op, double value) {
            for (Ability passive : hero.getPassiveAbilities()) {
                if (passive.getEnergyCost() <= 0) continue;
                if (op == Op.MULT) passive.getCooldownObject().addEnergyCostMultiplier(key, value);
                else passive.getCooldownObject().addEnergyCostFlat(key, value);
            }
        }

        @Override
        public void remove(Hero hero, Object key) {
            for (Ability passive : hero.getPassiveAbilities()) {
                passive.getCooldownObject().removeEnergyCostModifier(key);
            }
        }
    },
    /** Applies to every passive on the hero. */
    PASSIVE_COOLDOWN {
        @Override
        public void apply(Hero hero, Object key, Op op, double value) {
            for (Ability passive : hero.getPassiveAbilities()) {
                if (op == Op.MULT) passive.addCooldownMultiplier(key, value);
                else passive.addCooldownFlat(key, value);
            }
        }

        @Override
        public void remove(Hero hero, Object key) {
            for (Ability passive : hero.getPassiveAbilities()) {
                passive.removeCooldownModifier(key);
            }
        }
    },
    ENERGY_REGEN_PER_SECOND {
        @Override
        public void apply(Hero hero, Object key, Op op, double value) {
            if (op == Op.MULT) hero.getEnergy().addRegenMultiplier(key, value);
            else hero.getEnergy().addRegenFlat(key, value / Heroes.TICKS_PER_SECOND);
        }

        @Override
        public void remove(Hero hero, Object key) {
            hero.getEnergy().removeRegenModifier(key);
        }
    },
    MAX_ENERGY {
        @Override
        public void apply(Hero hero, Object key, Op op, double value) {
            if (op == Op.MULT) hero.getEnergy().addMaxEnergyMultiplier(key, value);
            else hero.getEnergy().addMaxEnergyFlat(key, value);
        }

        @Override
        public void remove(Hero hero, Object key) {
            hero.getEnergy().removeMaxEnergyModifier(key);
        }
    };

    public enum Op { MULT, ADD }

    public record Modifier(StatTarget target, Op op, double value) {
        public void apply(Hero hero, Object key) {
            target.apply(hero, key, op, value);
        }

        public void remove(Hero hero, Object key) {
            target.remove(hero, key);
        }
    }

    public abstract void apply(Hero hero, Object key, Op op, double value);
    public abstract void remove(Hero hero, Object key);

    private static void requireMult(StatTarget target, Op op) {
        if (op != Op.MULT) {
            throw new IllegalArgumentException("StatTarget " + target + " only supports 'mult', not 'add'");
        }
    }

    /** Parses a YAML {@code modifiers:} list of {@code {target, mult|add}} maps, failing loudly on malformed entries. */
    public static List<Modifier> parseList(ConfigurationSection section, String path, String context) {
        List<?> raw = section.getList(path);
        if (raw == null || raw.isEmpty()) {
            throw new IllegalStateException(context + " '" + path + "' must be a non-empty list");
        }
        List<Modifier> entries = new ArrayList<>(raw.size());
        for (int i = 0; i < raw.size(); i++) {
            Object item = raw.get(i);
            if (!(item instanceof Map<?, ?> map)) {
                throw new IllegalStateException(context + " '" + path + "[" + i + "]' must be a map");
            }
            Object targetRaw = map.get("target");
            if (targetRaw == null) {
                throw new IllegalStateException(context + " '" + path + "[" + i + "]' missing 'target'");
            }
            StatTarget target = StatTarget.valueOf(targetRaw.toString().toUpperCase(Locale.ROOT));

            boolean hasMult = map.containsKey("mult");
            boolean hasAdd = map.containsKey("add");
            if (hasMult == hasAdd) {
                throw new IllegalStateException(context + " '" + path + "[" + i
                        + "]' must specify exactly one of 'mult' or 'add'");
            }
            Object valueRaw = hasMult ? map.get("mult") : map.get("add");
            if (!(valueRaw instanceof Number num)) {
                throw new IllegalStateException(context + " '" + path + "[" + i
                        + "]' operator value must be numeric");
            }
            Op op = hasMult ? Op.MULT : Op.ADD;
            if ((target == DAMAGE_TAKEN || target == DAMAGE_DEALT || target == KNOCKBACK_TAKEN) && op != Op.MULT) {
                throw new IllegalStateException(context + " '" + path + "[" + i + "]': "
                        + target + " only supports 'mult'");
            }
            entries.add(new Modifier(target, op, num.doubleValue()));
        }
        return List.copyOf(entries);
    }
}
