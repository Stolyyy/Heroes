package me.stolyy.heroes.ability.template;

import me.stolyy.heroes.ability.AbilityProgress;
import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.ability.Ammo;
import me.stolyy.heroes.ability.Cooldown;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Base template for outer abilities that compose one or more inner {@link BaseAbility} instances
 * (protean form families, projectile children, secondary shockwaves) and forward lifecycle hooks,
 * dormancy, death, owner-loss, ammo ticking, windup state, and stat modifiers to all of them.
 */
public abstract class CompositeAbility extends BaseAbility {
    private final List<BaseAbility> children = new ArrayList<>();

    protected CompositeAbility(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
    }

    protected final <T extends BaseAbility> T addChild(T child) {
        child.inheritNameIfDefault(getName());
        children.add(child);
        return child;
    }

    protected final List<BaseAbility> children() {
        return Collections.unmodifiableList(children);
    }

    /** Override to return false when inactive child clips/stocks should not regen in the background. */
    protected boolean ticksInactiveChildAmmo() {
        return true;
    }

    @Override
    public void initialize(Hero hero) {
        for (BaseAbility child : children) {
            child.initialize(hero);
        }
    }

    @Override
    protected final void onTick(Hero hero) {
        boolean dormant = hero.isEliminated();
        Ammo activeAmmo = getAmmo();
        boolean tickInactiveAmmo = ticksInactiveChildAmmo();
        for (BaseAbility child : children) {
            if (!dormant || child.isIndependent()) {
                child.tick(hero);
                if (!dormant && tickInactiveAmmo && child.getAmmo() != null && child.getAmmo() != activeAmmo) {
                    child.getAmmo().tick();
                }
            }
        }
        onCompositeTick(hero);
    }

    @Override
    public boolean isWindingUp() {
        if (super.isWindingUp()) return true;
        for (BaseAbility child : children) {
            if (child.isWindingUp()) return true;
        }
        return false;
    }

    @Override
    public boolean isIndependent() {
        for (BaseAbility child : children) {
            if (child.isIndependent()) return true;
        }
        return false;
    }

    @Override
    public AbilityProgress progress(Hero hero) {
        AbilityProgress own = super.progress(hero);
        return new AbilityProgress(own.type(), own.cooldown(), own.charges(), own.ammo(),
                children.stream().map(child -> child.progress(hero)).toList());
    }

    @Override
    public void resume(AbilityProgress progress) {
        super.resume(progress);
        for (int i = 0; i < Math.min(children.size(), progress.children().size()); i++) {
            children.get(i).resume(progress.children().get(i));
        }
    }

    @Override
    public List<Cooldown> getAllCooldowns() {
        List<Cooldown> all = new ArrayList<>();
        all.add(getCooldownObject());
        for (BaseAbility child : children) {
            all.addAll(child.getAllCooldowns());
        }
        return all;
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        for (BaseAbility child : children) {
            child.onDeath(hero);
        }
        onCompositeDeath(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        for (BaseAbility child : children) {
            child.onOwnerLost(hero);
        }
        onCompositeOwnerLost(hero);
    }

    @Override
    public void onJabHit(Hero hero, LivingEntity victim) {
        super.onJabHit(hero, victim);
        for (BaseAbility child : children) child.onJabHit(hero, victim);
    }

    @Override
    public void onJabSwing(Hero hero) {
        super.onJabSwing(hero);
        for (BaseAbility child : children) child.onJabSwing(hero);
    }

    @Override
    public void onAbilityHit(Hero hero, Ability ability, LivingEntity victim) {
        super.onAbilityHit(hero, ability, victim);
        for (BaseAbility child : children) child.onAbilityHit(hero, ability, victim);
    }

    @Override
    public void onAbilityUse(Hero hero, Ability ability) {
        super.onAbilityUse(hero, ability);
        for (BaseAbility child : children) child.onAbilityUse(hero, ability);
    }

    @Override
    public void onDamageTaken(Hero hero, Entity source, double amount) {
        super.onDamageTaken(hero, source, amount);
        for (BaseAbility child : children) child.onDamageTaken(hero, source, amount);
    }

    @Override
    public void onDamageDealt(Hero hero, LivingEntity victim, double amount) {
        super.onDamageDealt(hero, victim, amount);
        for (BaseAbility child : children) child.onDamageDealt(hero, victim, amount);
    }

    @Override
    public void onKnockbackTaken(Hero hero, Entity source, Vector knockback) {
        super.onKnockbackTaken(hero, source, knockback);
        for (BaseAbility child : children) child.onKnockbackTaken(hero, source, knockback);
    }

    @Override
    public void onLand(Hero hero) {
        super.onLand(hero);
        for (BaseAbility child : children) child.onLand(hero);
    }

    @Override
    public void onDoubleJump(Hero hero) {
        super.onDoubleJump(hero);
        for (BaseAbility child : children) child.onDoubleJump(hero);
    }

    @Override
    public void onKill(Hero hero, LivingEntity victim) {
        super.onKill(hero, victim);
        for (BaseAbility child : children) child.onKill(hero, victim);
    }

    @Override
    public void onStatsReset(Hero hero) {
        super.onStatsReset(hero);
        for (BaseAbility child : children) child.onStatsReset(hero);
    }

    @Override
    public void addDamageMultiplier(Object key, double mult) {
        super.addDamageMultiplier(key, mult);
        for (BaseAbility child : children) child.addDamageMultiplier(key, mult);
    }

    @Override
    public void addDamageFlat(Object key, double delta) {
        super.addDamageFlat(key, delta);
        for (BaseAbility child : children) child.addDamageFlat(key, delta);
    }

    @Override
    public void removeDamageModifier(Object key) {
        super.removeDamageModifier(key);
        for (BaseAbility child : children) child.removeDamageModifier(key);
    }

    @Override
    public void addKnockbackMultiplier(Object key, double mult) {
        super.addKnockbackMultiplier(key, mult);
        for (BaseAbility child : children) child.addKnockbackMultiplier(key, mult);
    }

    @Override
    public void addKnockbackFlat(Object key, double delta) {
        super.addKnockbackFlat(key, delta);
        for (BaseAbility child : children) child.addKnockbackFlat(key, delta);
    }

    @Override
    public void removeKnockbackModifier(Object key) {
        super.removeKnockbackModifier(key);
        for (BaseAbility child : children) child.removeKnockbackModifier(key);
    }

    @Override
    public void addRadiusMultiplier(Object key, double mult) {
        super.addRadiusMultiplier(key, mult);
        for (BaseAbility child : children) child.addRadiusMultiplier(key, mult);
    }

    @Override
    public void addRadiusFlat(Object key, double delta) {
        super.addRadiusFlat(key, delta);
        for (BaseAbility child : children) child.addRadiusFlat(key, delta);
    }

    @Override
    public void removeRadiusModifier(Object key) {
        super.removeRadiusModifier(key);
        for (BaseAbility child : children) child.removeRadiusModifier(key);
    }

    protected void onCompositeTick(Hero hero) {}
    protected void onCompositeDeath(Hero hero) {}
    protected void onCompositeOwnerLost(Hero hero) {}
}
