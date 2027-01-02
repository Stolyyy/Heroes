package me.stolyy.heroes.ability;

import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.List;

/**
 * Contract for hero abilities and passives covering activation, cooldown/ammo tracking,
 * hero event callbacks, and keyed stat modifiers.
 */
public interface Ability {
    String getName();
    /** Display name shown on the hotbar item. Discrete protean slots override this to show the active form's name. */
    default String getHotbarName(Hero hero) { return getName(); }
    String getDescription();
    AbilityType getType();
    long getCooldown(); // Configured duration in ms
    int getEnergyCost();
    Ammo getAmmo();
    
    // The stateful cooldown tracker for this instance
    Cooldown getCooldownObject();

    /**
     * The cooldown the hotbar slot should render. Variant families (one slot, several sub-abilities
     * with their own timers) override this to show whichever timer actually gates the cast the
     * player is currently aiming, so the item can't read "Ready" and then refuse.
     */
    default Cooldown getDisplayCooldown(Hero hero) { return getCooldownObject(); }

    /**
     * Every cooldown this ability owns, including sub-ability timers. Used by admin tooling
     * (/forceready) so a variant family isn't left half-locked.
     */
    default List<Cooldown> getAllCooldowns() { return List.of(getCooldownObject()); }
    
    /** Where this ability stands with its cooldown and ammo. Take it before the hero is cleaned up. */
    default AbilityProgress progress(Hero hero) {
        Cooldown cooldown = getCooldownObject();
        // Out in the world with its cooldown yet to start: it ends with the old hero, so the whole cooldown is due.
        double remaining = isDeployed(hero) ? 1 : cooldown.remainingShare();
        return new AbilityProgress(getClass(), remaining, cooldown.chargesShare(), null, List.of());
    }

    /** Puts a freshly built ability where {@code progress} left off. */
    default void resume(AbilityProgress progress) {
        getCooldownObject().resume(progress.cooldown(), progress.charges());
    }

    // Returns true if ability was successfully used (triggering cooldown)
    boolean execute(Hero hero);
    boolean canExecute(Hero hero);

    // Initialization hook for true passives or setup
    default void initialize(Hero hero) {}

    // Callbacks for ability interactions
    default void onHit(Hero attacker, LivingEntity victim) {}
    default void onHitWall(Hero hero, Location location) {}
    default void onExpire(Hero hero, Location location) {}
    
    // Death cleanup. Default behavior lives in BaseAbility: resets cooldown if the ability
    // is currently in-use. Abilities that need additional cleanup should override and call
    // super.onDeath(hero) to preserve the cooldown reset.
    default void onDeath(Hero hero) {}
    default void onKill(Hero hero, LivingEntity victim) {}

    /**
     * Lifecycle: independent abilities have released state that acts on the world without
     * a live, playing hero — in-flight projectiles, planted objects, minion duration reapers.
     * When a hero is ELIMINATED it goes dormant: normal ticking stops, but abilities returning
     * true here keep receiving {@link #tick(Hero)} so their detached state resolves naturally.
     * Character-bound abilities (dashes, buffs, climbs) stay false — the safe default.
     */
    default boolean isIndependent() { return false; }

    /**
     * True while this ability is out in the world and cannot be cast again, with no cooldown running yet
     * (an orb still flying whose cooldown starts when it ends). Its slot icon reads not ready for that stretch.
     */
    default boolean isDeployed(Hero hero) { return false; }

    /**
     * Whether this ability's effect can reach a target through solid geometry. Melee, dash,
     * and buff/passive abilities default true — a wall check only makes sense for something
     * that travels, and {@code BotCombat} is the main consumer.
     * {@link me.stolyy.heroes.ability.template.RangedAbility} overrides this with its own
     * {@code pierces_walls} config field (default false).
     */
    default boolean piercesWalls() { return true; }

    /**
     * Lifecycle: fired ONLY when the hero reference is lost for good — logout or game-end
     * teardown (via {@link Hero#cleanup()}). Never fired on death, respawn, or elimination.
     * Override to expire detached world state (remove projectile displays, planted objects).
     */
    default void onOwnerLost(Hero hero) {}

    /** Called when {@link Hero#resetStats} restores base stats (e.g. match start, practice reset). */
    default void onStatsReset(Hero hero) {}

    // Global Hooks
    default void onJabHit(Hero hero, LivingEntity victim) {}
    default void onJabSwing(Hero hero) {}
    default void onAbilityHit(Hero hero, Ability ability, LivingEntity victim) {}
    default void onAbilityUse(Hero hero, Ability ability) {}
    default void onDamageTaken(Hero hero, Entity source, double amount) {}
    /** Fired for every hit of this hero's that did damage, jabs included; {@code amount} is after every multiplier. */
    default void onDamageDealt(Hero hero, LivingEntity victim, double amount) {}
    /**
     * {@code knockback} is the velocity the hit adds, before Interactions merges it with the
     * hero's current velocity; a zero vector means the hit's knockback was fully mitigated.
     */
    default void onKnockbackTaken(Hero hero, Entity source, Vector knockback) {}
    default void onLand(Hero hero) {}
    default void onDoubleJump(Hero hero) {}
    default void tick(Hero hero) {}
    /** SMASH cooldown (ms) removed when a hit from this ability lands; see templates.yml ability.ult_charge_ms. */
    default long ultChargeMs(Hero hero) { return hero.defaultAbilityUltChargeMs(); }

    /**
     * Overrides the text shown during the ability's active phase.
     * Return null to use the default time-remaining countdown (e.g. "7s").
     *
     * <p>For a SMASH slot this doubles as the activity signal: a non-null return keeps the ult HUD
     * open even when {@code isInUse()} is false, which is how charge-based ults with no fixed
     * {@code active_duration} (Bulk's multi-slam) stay on screen. Such an ability MUST return null
     * the moment it finishes, or the HUD never clears. Timed abilities return null throughout and
     * are driven purely by {@code isInUse()}.
     * Example: Bulk's ult returns "3 smashes left" instead of seconds.
     */
    default String getActiveStatusText() { return null; }

    /**
     * A primary's own action bar line, drawn in place of the standard "Primary:" bar for as long as it is
     * non-null. Status effect labels are still put in front of it.
     */
    default Component getActionBar(Hero hero) { return null; }

    /** Extra lore lines appended to this passive's hotbar reference card. */
    default List<Component> passiveCardExtras(Controller controller) { return List.of(); }

    /** Return true while this ability prevents manual Q-reloading the hero's primary clip. */
    default boolean blocksManualReload(Hero hero) { return false; }

    /** Side-effect hook invoked when cosmetics are applied to a hero wearing this ability. */
    default void onCosmeticsApplied(Controller controller) {}

    // Dynamic Modification
    default void addDamageMultiplier(Object key, double mult) {}
    default void addDamageFlat(Object key, double delta) {}
    default void removeDamageModifier(Object key) {}
    default double getDamage() { return 0; }

    default void addKnockbackMultiplier(Object key, double mult) {}
    default void addKnockbackFlat(Object key, double delta) {}
    default void removeKnockbackModifier(Object key) {}
    default double getKnockback() { return 0; }

    default void addRadiusMultiplier(Object key, double mult) {}
    default void addRadiusFlat(Object key, double delta) {}
    default void removeRadiusModifier(Object key) {}
    default double getRadius() { return 0; }

    default void addCooldownMultiplier(Object key, double mult) {}
    default void addCooldownFlat(Object key, double deltaMs) {}
    default void removeCooldownModifier(Object key) {}
}
