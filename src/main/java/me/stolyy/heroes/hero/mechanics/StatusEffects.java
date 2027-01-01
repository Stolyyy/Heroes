package me.stolyy.heroes.hero.mechanics;

import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.control.BotController;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.util.TemplateConfig;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

/**
 * Per-hero status effect registry driven by generic toggle/feedback specs with optional presets
 * layered over {@code templates.yml status.defaults}.
 *
 * <p>Abilities apply effects through {@link #applyTo} so hero and non-hero targets (practice dummies)
 * share one entry point. Restrictions are the union of all active effects. End feedback plays on
 * expiry, knockback break, and explicit source removal ({@link #removeAllFrom}), and is skipped when
 * effects are cleared by death, respawn, elimination, or {@link Hero#cleanup()}.
 */
public final class StatusEffects {
    private static final double HOLD_EPSILON_SQ = 0.01 * 0.01;
    // Held entities are pulled back by velocity, never teleported: a player teleport carries an
    // absolute rotation, which snaps a turning victim's view back to where the server last saw it.
    // The pull returns this share of the drift per tick. The server sees a player's answer to a
    // velocity one round trip later, so too high a share overshoots and grows; 0.15 settles at
    // pings up to roughly 300 ms, and leaves a held player who air-strafes (air control ignores
    // walk speed) about 0.15 blocks off the anchor.
    private static final double HOLD_PULL_PER_TICK = 0.15;
    // For this many ticks after a hold starts, its anchor follows the victim instead of holding
    // them: a client keeps its pre-hold momentum until the zero velocity reaches it, and that
    // latency must be neither pulled back nor taken for a teleport out of the hold.
    private static final int HOLD_SETTLE_TICKS = 6;
    private static final Object MOVE_MODIFIER_KEY = new Object();
    private static final Object HOLD_MODIFIER_KEY = new Object();

    // Active hero instances currently carrying at least one effect, for O(active) removeAllFrom.
    private static final Set<Hero> ACTIVE_HEROES = ConcurrentHashMap.newKeySet();
    // Non-hero victims (practice dummies): no inputs to block, but timers, hold, knockback break,
    // feedback, and onExpire callbacks run identically so finishers and status cues work in practice.
    private static final Map<UUID, List<ActiveEffect>> NON_HERO_EFFECTS = new HashMap<>();

    /**
     * Validates {@code templates.yml} {@code status.defaults} and every entry under
     * {@code status.presets} at startup so malformed toggles, feedback blocks, or missing
     * {@code messages.yml status.indicator.<preset>} keys surface immediately even when unused.
     */
    public static void validatePresets() {
        Spec.validateDefaults();
        for (String presetId : TemplateConfig.getConfigKeys("status.presets")) {
            Spec.resolve(null, presetId, presetId.toLowerCase(Locale.ROOT), -1L);
        }
    }

    public enum Restriction {
        MOVE,
        JUMP,
        ABILITIES,
        JAB
    }

    /** Sound and visual hooks resolved across ability block, preset, and {@code templates.yml status.defaults}. */
    public record Feedback(
            SoundEffect applySound,
            VisualEffect applyVisual,
            SoundEffect endSound,
            VisualEffect endVisual,
            SoundEffect loopSound,
            VisualEffect loopVisual,
            int loopIntervalTicks
    ) {}

    /**
     * Immutable specification for a status effect resolved in three layers:
     * ability status block → optional preset in {@code templates.yml status.presets} → {@code status.defaults}.
     */
    public record Spec(
            String id,
            long durationMs,
            boolean blockMove,
            boolean blockJump,
            boolean blockAbilities,
            boolean blockJab,
            boolean hold,
            double holdBreakDistance,
            boolean breakOnKnockback,
            double breakKnockbackMin,
            boolean breakKnockbackAddsUp,
            double speedMultiplier,
            double gravityMultiplier,
            double knockbackTakenMultiplier,
            long hitReductionMs,
            Feedback feedback
    ) {
        /** Reads a timed {@code status:} section ({@code duration} required, plus {@code preset} and/or {@code id}). */
        public static Spec fromConfig(ConfigurationSection parent) {
            return fromConfig(parent, "status");
        }

        /** Reads a timed status section at {@code key} ({@code duration} required, plus {@code preset} and/or {@code id}). */
        public static Spec fromConfig(ConfigurationSection parent, String key) {
            ConfigurationSection section = Configs.requireSection(parent, key);
            double durationSec = Configs.requireDouble(section, "duration");
            if (!Double.isFinite(durationSec) || durationSec < 0) {
                throw new IllegalStateException("Status block '" + section.getCurrentPath()
                        + "' has invalid duration: " + durationSec);
            }
            return parseSection(section, Math.round(durationSec * 1000.0));
        }

        /** Reads an indefinite {@code status:} section (no fixed duration; rejects a {@code duration} key). */
        public static Spec fromConfigIndefinite(ConfigurationSection parent) {
            return fromConfigIndefinite(parent, "status");
        }

        /** Reads an indefinite status section at {@code key} (no fixed duration; rejects a {@code duration} key). */
        public static Spec fromConfigIndefinite(ConfigurationSection parent, String key) {
            ConfigurationSection section = Configs.requireSection(parent, key);
            if (section.contains("duration")) {
                throw new IllegalStateException("Indefinite status block '" + section.getCurrentPath()
                        + "' must not declare 'duration'");
            }
            return parseSection(section, -1L);
        }

        private static Spec parseSection(ConfigurationSection section, long durationMs) {
            String preset = section.contains("preset")
                    ? requireValidPreset(Configs.requireString(section, "preset"))
                    : null;
            String id;
            if (section.contains("id")) {
                id = Configs.requireString(section, "id").trim().toLowerCase(Locale.ROOT);
                if (id.isEmpty()) {
                    throw new IllegalStateException("Status block '" + section.getCurrentPath()
                            + "' has an empty 'id'");
                }
            } else if (preset != null) {
                id = preset;
            } else {
                throw new IllegalStateException("Status block '" + section.getCurrentPath()
                        + "' must declare 'preset' or 'id'");
            }
            return resolve(section, preset, id, durationMs);
        }

        private static void validateDefaults() {
            ConfigurationSection defaults = TemplateConfig.requireSection("status.defaults");
            resolveTogglesAndFeedback(null, null, defaults, "status.defaults");
        }

        private static Spec resolve(@Nullable ConfigurationSection ability, @Nullable String presetName,
                                    String id, long durationMs) {
            ConfigurationSection defaults = TemplateConfig.requireSection("status.defaults");
            ConfigurationSection preset = presetName != null
                    ? TemplateConfig.requireSection("status.presets." + presetName)
                    : null;
            GameConfigManager.getMessageString("status.indicator." + id);
            ResolvedBody body = resolveTogglesAndFeedback(ability, preset, defaults, id);
            return new Spec(
                    id,
                    durationMs,
                    body.blockMove,
                    body.blockJump,
                    body.blockAbilities,
                    body.blockJab,
                    body.hold,
                    body.holdBreakDistance,
                    body.breakOnKnockback,
                    body.breakKnockbackMin,
                    body.breakKnockbackAddsUp,
                    body.speedMultiplier,
                    body.gravityMultiplier,
                    body.knockbackTakenMultiplier,
                    body.hitReductionMs,
                    body.feedback
            );
        }

        private record ResolvedBody(
                boolean blockMove,
                boolean blockJump,
                boolean blockAbilities,
                boolean blockJab,
                boolean hold,
                double holdBreakDistance,
                boolean breakOnKnockback,
                double breakKnockbackMin,
                boolean breakKnockbackAddsUp,
                double speedMultiplier,
                double gravityMultiplier,
                double knockbackTakenMultiplier,
                long hitReductionMs,
                Feedback feedback
        ) {}

        private static ResolvedBody resolveTogglesAndFeedback(@Nullable ConfigurationSection ability,
                                                              @Nullable ConfigurationSection preset,
                                                              ConfigurationSection defaults,
                                                              String label) {
            boolean blockMove = resolveBoolean(ability, preset, defaults, "block_move");
            boolean blockJump = resolveBoolean(ability, preset, defaults, "block_jump");
            boolean blockAbilities = resolveBoolean(ability, preset, defaults, "block_abilities");
            boolean blockJab = resolveBoolean(ability, preset, defaults, "block_jab");
            boolean hold = resolveBoolean(ability, preset, defaults, "hold");
            double holdBreakDistance = resolveNonNegativeDouble(ability, preset, defaults, "hold_break_distance", label);
            if (holdBreakDistance == 0) {
                throw new IllegalStateException("Status '" + label + "' hold_break_distance must be > 0");
            }
            boolean breakOnKnockback = resolveBoolean(ability, preset, defaults, "break_on_knockback");
            double breakKnockbackMin = resolveNonNegativeDouble(ability, preset, defaults, "break_knockback_min", label);
            boolean breakKnockbackAddsUp = resolveBoolean(ability, preset, defaults, "break_knockback_adds_up");

            double speedMultiplier = resolveNonNegativeDouble(ability, preset, defaults, "speed_multiplier", label);
            double gravityMultiplier = resolveNonNegativeDouble(ability, preset, defaults, "gravity_multiplier", label);
            double knockbackTakenMultiplier = resolveNonNegativeDouble(ability, preset, defaults, "knockback_taken_multiplier", label);
            long hitReductionMs = resolveLong(ability, preset, defaults, "hit_reduction_ms");
            if (hitReductionMs < 0) {
                throw new IllegalStateException("Status '" + label
                        + "' hit_reduction_ms must be >= 0, got " + hitReductionMs);
            }

            int loopIntervalTicks = resolveInt(ability, preset, defaults, "loop_interval_ticks");
            if (loopIntervalTicks <= 0) {
                throw new IllegalStateException("Status '" + label
                        + "' loop_interval_ticks must be > 0, got " + loopIntervalTicks);
            }

            Feedback feedback = new Feedback(
                    resolveRequiredSound(ability, preset, defaults, "apply_sound"),
                    resolveOptionalVisual(ability, preset, defaults, "apply_visual"),
                    resolveOptionalSound(ability, preset, defaults, "end_sound"),
                    resolveOptionalVisual(ability, preset, defaults, "end_visual"),
                    resolveOptionalSound(ability, preset, defaults, "loop_sound"),
                    resolveOptionalVisual(ability, preset, defaults, "loop_visual"),
                    loopIntervalTicks
            );
            return new ResolvedBody(
                    blockMove, blockJump, blockAbilities, blockJab, hold, holdBreakDistance, breakOnKnockback,
                    breakKnockbackMin, breakKnockbackAddsUp, speedMultiplier, gravityMultiplier, knockbackTakenMultiplier, hitReductionMs,
                    feedback);
        }

        private static double resolveNonNegativeDouble(@Nullable ConfigurationSection ability,
                                                       @Nullable ConfigurationSection preset,
                                                       ConfigurationSection defaults,
                                                       String key,
                                                       String label) {
            double value;
            if (ability != null && ability.contains(key)) value = Configs.requireDouble(ability, key);
            else if (preset != null && preset.contains(key)) value = Configs.requireDouble(preset, key);
            else value = Configs.requireDouble(defaults, key);
            if (!Double.isFinite(value) || value < 0) {
                throw new IllegalStateException("Status '" + label
                        + "' " + key + " must be finite and >= 0, got " + value);
            }
            return value;
        }

        private static long resolveLong(@Nullable ConfigurationSection ability,
                                        @Nullable ConfigurationSection preset,
                                        ConfigurationSection defaults,
                                        String key) {
            if (ability != null && ability.contains(key)) return Configs.requireLong(ability, key);
            if (preset != null && preset.contains(key)) return Configs.requireLong(preset, key);
            return Configs.requireLong(defaults, key);
        }

        private static boolean resolveBoolean(@Nullable ConfigurationSection ability,
                                              @Nullable ConfigurationSection preset,
                                              ConfigurationSection defaults,
                                              String key) {
            if (ability != null && ability.contains(key)) return Configs.requireBoolean(ability, key);
            if (preset != null && preset.contains(key)) return Configs.requireBoolean(preset, key);
            return Configs.requireBoolean(defaults, key);
        }

        private static int resolveInt(@Nullable ConfigurationSection ability,
                                      @Nullable ConfigurationSection preset,
                                      ConfigurationSection defaults,
                                      String key) {
            if (ability != null && ability.contains(key)) return Configs.requireInt(ability, key);
            if (preset != null && preset.contains(key)) return Configs.requireInt(preset, key);
            return Configs.requireInt(defaults, key);
        }

        private static SoundEffect resolveRequiredSound(@Nullable ConfigurationSection ability,
                                                        @Nullable ConfigurationSection preset,
                                                        ConfigurationSection defaults,
                                                        String key) {
            ConfigurationSection owner = pickLayer(ability, preset, defaults, key);
            if (owner == null) {
                throw new IllegalStateException("Missing required status sound '" + key
                        + "' (expected in status block, preset, or templates.yml status.defaults)");
            }
            return new SoundEffect(Configs.requireSection(owner, key));
        }

        private static SoundEffect resolveOptionalSound(@Nullable ConfigurationSection ability,
                                                        @Nullable ConfigurationSection preset,
                                                        ConfigurationSection defaults,
                                                        String key) {
            ConfigurationSection owner = pickLayer(ability, preset, defaults, key);
            return owner == null ? SoundEffect.NONE : SoundEffect.optional(owner, key);
        }

        private static VisualEffect resolveOptionalVisual(@Nullable ConfigurationSection ability,
                                                          @Nullable ConfigurationSection preset,
                                                          ConfigurationSection defaults,
                                                          String key) {
            ConfigurationSection owner = pickLayer(ability, preset, defaults, key);
            return owner == null ? VisualEffect.NONE : VisualEffect.optional(owner, key);
        }

        private static @Nullable ConfigurationSection pickLayer(@Nullable ConfigurationSection ability,
                                                                @Nullable ConfigurationSection preset,
                                                                ConfigurationSection defaults,
                                                                String key) {
            if (ability != null && ability.contains(key)) return ability;
            if (preset != null && preset.contains(key)) return preset;
            if (defaults.contains(key)) return defaults;
            return null;
        }

        private static String requireValidPreset(String rawPreset) {
            String preset = rawPreset.toLowerCase(Locale.ROOT);
            if (!TemplateConfig.getConfigKeys("status.presets").contains(preset)) {
                throw new IllegalStateException("Unknown status preset '" + rawPreset
                        + "' (expected a key under templates.yml status.presets)");
            }
            return preset;
        }
    }

    /** One active status instance held by a victim. */
    public static final class ActiveEffect {
        private final Spec spec;
        private final Object source;
        private final @Nullable Hero applier;
        private long expiresAtMs;
        private final int appliedTick;
        private @Nullable Location holdAnchor;
        private final @Nullable Runnable onExpire;
        private int ticksElapsed;
        private double knockbackTaken;

        private ActiveEffect(Spec spec, Object source, @Nullable Hero applier, long expiresAtMs,
                             int appliedTick, @Nullable Location holdAnchor, @Nullable Runnable onExpire) {
            this.spec = spec;
            this.source = source;
            this.applier = applier;
            this.expiresAtMs = expiresAtMs;
            this.appliedTick = appliedTick;
            this.holdAnchor = holdAnchor;
            this.onExpire = onExpire;
        }

        /** Counts a hit's knockback; true when the effect ends from it. */
        private boolean breaksFrom(double strength) {
            if (!spec.breakOnKnockback()) return false;
            knockbackTaken += strength;
            return (spec.breakKnockbackAddsUp() ? knockbackTaken : strength) >= spec.breakKnockbackMin();
        }

        public String id() { return spec.id(); }
        public Spec spec() { return spec; }
        public Object source() { return source; }
        public @Nullable Hero applier() { return applier; }
        /** Wall-clock expiry timestamp in ms, or {@code -1} when the effect has no fixed duration. */
        public long expiresAtMs() { return expiresAtMs; }
        public boolean hasDuration() { return expiresAtMs >= 0; }

        public long remainingMs() {
            if (expiresAtMs < 0) return -1L;
            return Math.max(0L, expiresAtMs - System.currentTimeMillis());
        }
    }

    private final List<ActiveEffect> effects = new ArrayList<>();
    // When each source last had an effect of its own land on this hero, announced or not: a source
    // that keeps re-applying (a multi-hit slow) is announced once, not on every hit.
    private final Map<Object, Long> lastAppliedBySource = new IdentityHashMap<>();
    private boolean moveLocked;
    private boolean holdLocked;
    private final Set<ActiveEffect> appliedSpeedEffects = new HashSet<>();
    private final Set<ActiveEffect> appliedGravityEffects = new HashSet<>();
    private final Set<ActiveEffect> appliedKnockbackEffects = new HashSet<>();

    // --- Static entry points (Hero + non-Hero victims) ---

    /**
     * Applies {@code spec} to {@code victim}, replacing any previous effect from {@code source}.
     * Works for both {@link Hero} victims and non-hero entities (practice dummies).
     */
    public static boolean applyTo(LivingEntity victim, Spec spec, Object source,
                                  @Nullable Hero applier, @Nullable Runnable onExpire) {
        Objects.requireNonNull(victim, "victim must not be null");
        Objects.requireNonNull(spec, "spec must not be null");
        Objects.requireNonNull(source, "source must not be null");
        if (!victim.isValid() || victim.isDead()) return false;

        long expiresAt = spec.durationMs() >= 0 ? System.currentTimeMillis() + spec.durationMs() : -1L;
        Location anchor = spec.hold() ? victim.getLocation().clone() : null;
        ActiveEffect effect = new ActiveEffect(spec, source, applier, expiresAt, Bukkit.getCurrentTick(), anchor, onExpire);

        Hero victimHero = HeroManager.getHero(victim);
        if (victimHero != null) {
            if (victimHero.isRespawning() || victimHero.isEliminated()) return false;
            victimHero.status().apply(victimHero, effect);
            return true;
        }

        UUID id = victim.getUniqueId();
        List<ActiveEffect> list = NON_HERO_EFFECTS.computeIfAbsent(id, k -> new ArrayList<>());
        boolean isRefresh = list.removeIf(e -> e.source == source);
        list.add(effect);
        syncNonHeroHold(victim, list);
        if (!isRefresh) {
            playApplyFeedback(victim.getLocation(), null, effect);
        }
        return true;
    }

    /** True if {@code victim} currently has an active status applied by {@code source}. */
    public static boolean hasFrom(LivingEntity victim, Object source) {
        Hero hero = HeroManager.getHero(victim);
        if (hero != null) return hero.status().hasFromSource(source);
        List<ActiveEffect> list = NON_HERO_EFFECTS.get(victim.getUniqueId());
        if (list == null) return false;
        for (ActiveEffect e : list) {
            if (e.source == source) return true;
        }
        return false;
    }

    /** Removes any active effect applied by {@code source} from {@code victim} without firing {@code onExpire}. */
    public static void removeFrom(LivingEntity victim, Object source) {
        Objects.requireNonNull(victim, "victim must not be null");
        Objects.requireNonNull(source, "source must not be null");
        Hero hero = HeroManager.getHero(victim);
        if (hero != null) {
            hero.status().removeFrom(hero, source);
            return;
        }
        List<ActiveEffect> list = NON_HERO_EFFECTS.get(victim.getUniqueId());
        if (list == null) return;
        List<ActiveEffect> removed = extractMatching(list, e -> e.source == source);
        if (!removed.isEmpty()) {
            if (victim.isValid()) {
                syncNonHeroHold(victim, list);
                if (!victim.isDead()) {
                    Location loc = victim.getLocation();
                    for (ActiveEffect e : removed) {
                        playEndFeedback(loc, null, e);
                    }
                }
            }
            if (list.isEmpty()) NON_HERO_EFFECTS.remove(victim.getUniqueId());
        }
    }

    /** Removes every active effect applied by {@code source} across all victims without firing {@code onExpire}. */
    public static void removeAllFrom(Object source) {
        for (Hero hero : new ArrayList<>(ACTIVE_HEROES)) {
            hero.status().removeFrom(hero, source);
        }
        Iterator<Map.Entry<UUID, List<ActiveEffect>>> it = NON_HERO_EFFECTS.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, List<ActiveEffect>> entry = it.next();
            List<ActiveEffect> list = entry.getValue();
            List<ActiveEffect> removed = extractMatching(list, e -> e.source == source);
            if (!removed.isEmpty()) {
                Entity entity = Bukkit.getEntity(entry.getKey());
                if (entity instanceof LivingEntity living && living.isValid()) {
                    syncNonHeroHold(living, list);
                    if (!living.isDead()) {
                        Location loc = living.getLocation();
                        for (ActiveEffect e : removed) {
                            playEndFeedback(loc, null, e);
                        }
                    }
                }
                if (list.isEmpty()) it.remove();
            }
        }
    }

    /**
     * Ends every {@code break_on_knockback} effect on {@code victim} whose {@code break_knockback_min} is at most
     * {@code strength} (the speed in blocks per tick the hit launches them at), without firing {@code onExpire}.
     */
    public static void onKnockbackTaken(LivingEntity victim, double strength) {
        Predicate<ActiveEffect> broken = e -> e.breaksFrom(strength);
        Hero hero = HeroManager.getHero(victim);
        if (hero != null) {
            hero.status().endMatching(hero, broken);
            return;
        }
        List<ActiveEffect> list = NON_HERO_EFFECTS.get(victim.getUniqueId());
        if (list == null) return;
        endNonHeroMatching(victim, list, broken);
        if (list.isEmpty()) NON_HERO_EFFECTS.remove(victim.getUniqueId());
    }

    /** Shortens timed effects with {@code hit_reduction_ms > 0} on {@code victim} (ignoring same-tick applies). */
    public static void onDamageTaken(LivingEntity victim) {
        Hero hero = HeroManager.getHero(victim);
        if (hero != null) {
            reduceOnDamage(hero.status().effects);
            return;
        }
        List<ActiveEffect> list = NON_HERO_EFFECTS.get(victim.getUniqueId());
        if (list != null) {
            reduceOnDamage(list);
        }
    }

    private static void reduceOnDamage(List<ActiveEffect> list) {
        int currentTick = Bukkit.getCurrentTick();
        for (ActiveEffect e : list) {
            if (e.expiresAtMs < 0) continue;
            long reduction = e.spec.hitReductionMs();
            if (reduction <= 0 || e.appliedTick == currentTick) continue;
            e.expiresAtMs = Math.max(0L, e.expiresAtMs - reduction);
        }
    }

    /** True if {@code victim} currently has any active {@code hold: true} effect. */
    public static boolean isHeld(LivingEntity victim) {
        Hero hero = HeroManager.getHero(victim);
        if (hero != null) return hero.status().isHeld();
        List<ActiveEffect> list = NON_HERO_EFFECTS.get(victim.getUniqueId());
        if (list == null) return false;
        for (ActiveEffect e : list) {
            if (e.spec.hold()) return true;
        }
        return false;
    }

    /** Ticks non-hero (practice dummy) status timers, loop feedback, and holds. Called once per server tick. */
    public static void tickNonHeroEffects() {
        if (NON_HERO_EFFECTS.isEmpty()) return;
        long now = System.currentTimeMillis();
        List<Runnable> expiredCallbacks = null;

        Iterator<Map.Entry<UUID, List<ActiveEffect>>> it = NON_HERO_EFFECTS.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, List<ActiveEffect>> entry = it.next();
            Entity entity = Bukkit.getEntity(entry.getKey());
            if (!(entity instanceof LivingEntity living) || !living.isValid() || living.isDead()) {
                it.remove();
                continue;
            }
            List<ActiveEffect> list = entry.getValue();
            List<ActiveEffect> ended = null;
            List<ActiveEffect> looped = null;
            boolean changed = false;
            Iterator<ActiveEffect> effectIt = list.iterator();
            while (effectIt.hasNext()) {
                ActiveEffect e = effectIt.next();
                if (e.expiresAtMs >= 0 && now >= e.expiresAtMs) {
                    effectIt.remove();
                    changed = true;
                    if (ended == null) ended = new ArrayList<>();
                    ended.add(e);
                    if (e.onExpire != null) {
                        if (expiredCallbacks == null) expiredCallbacks = new ArrayList<>();
                        expiredCallbacks.add(e.onExpire);
                    }
                } else {
                    e.ticksElapsed++;
                    if (e.ticksElapsed % e.spec.feedback().loopIntervalTicks() == 0) {
                        if (looped == null) looped = new ArrayList<>();
                        looped.add(e);
                    }
                }
            }
            if (changed) syncNonHeroHold(living, list);
            Location loc = living.getLocation();
            if (ended != null) {
                for (ActiveEffect e : ended) {
                    playEndFeedback(loc, null, e);
                }
            }
            if (looped != null) {
                for (ActiveEffect e : looped) {
                    playLoopFeedback(loc, null, e);
                }
            }
            if (!list.isEmpty()) enforceNonHeroHold(living, list);
            if (list.isEmpty()) it.remove();
        }

        if (expiredCallbacks != null) {
            for (Runnable callback : expiredCallbacks) {
                callback.run();
            }
        }
    }

    /** Clears all non-hero status entries without callbacks or end feedback (plugin shutdown / practice reset). */
    public static void clearAllNonHero() {
        for (Map.Entry<UUID, List<ActiveEffect>> entry : NON_HERO_EFFECTS.entrySet()) {
            Entity entity = Bukkit.getEntity(entry.getKey());
            if (entity instanceof LivingEntity living && living.isValid()) {
                AttributeInstance gravity = Objects.requireNonNull(living.getAttribute(Attribute.GRAVITY));
                gravity.setBaseValue(gravity.getDefaultValue());
            }
        }
        NON_HERO_EFFECTS.clear();
    }

    // --- Instance queries (per-Hero) ---

    public boolean blocks(Restriction restriction) {
        for (ActiveEffect e : effects) {
            Spec s = e.spec;
            boolean blocked = switch (restriction) {
                case MOVE -> s.blockMove() || s.hold();
                case JUMP -> s.blockJump() || s.hold();
                case ABILITIES -> s.blockAbilities();
                case JAB -> s.blockJab();
            };
            if (blocked) return true;
        }
        return false;
    }

    public boolean isHeld() {
        for (ActiveEffect e : effects) {
            if (e.spec.hold()) return true;
        }
        return false;
    }

    public boolean has(String id) {
        for (ActiveEffect e : effects) {
            if (e.spec.id().equals(id)) return true;
        }
        return false;
    }

    public boolean hasFromSource(Object source) {
        for (ActiveEffect e : effects) {
            if (e.source == source) return true;
        }
        return false;
    }

    public List<ActiveEffect> active() {
        return Collections.unmodifiableList(effects);
    }

    // --- Instance lifecycle (called by Hero) ---

    private void apply(Hero hero, ActiveEffect effect) {
        boolean isRefresh = effects.removeIf(e -> e.source == effect.source);
        effects.add(effect);
        ACTIVE_HEROES.add(hero);
        syncModifiers(hero);
        if (effect.spec.hold()) {
            hero.getController().setVelocity(new Vector(0, 0, 0));
        }
        if (!isRefresh && effect.applier() != hero) {
            Controller controller = hero.getController();
            playApplyFeedback(controller.getLocation(), controller, effect);
        }
        if (effect.applier() != hero) announce(hero, effect, isRefresh);
    }

    /**
     * Tells the victim in chat what just landed on them and who it came from. A refresh, or a
     * re-application from the same source inside {@code status-display.announce-quiet-seconds},
     * is not announced again.
     */
    private void announce(Hero hero, ActiveEffect effect, boolean isRefresh) {
        long now = System.currentTimeMillis();
        Long last = lastAppliedBySource.put(effect.source, now);
        if (isRefresh) return;
        if (last != null && now - last < GameConfigManager.getStatusAnnounceQuietMs()) return;

        String label = indicatorText(effect, effect.spec.durationMs());
        Hero applier = effect.applier();
        String raw;
        if (applier == null) {
            raw = GameConfigManager.getMessageString("status.announce.plain");
        } else if (effect.source instanceof Ability ability) {
            raw = GameConfigManager.getMessageString("status.announce.by-ability")
                    .replace("{attacker}", applier.getController().getEntity().getName())
                    .replace("{ability}", ability.getName());
        } else {
            raw = GameConfigManager.getMessageString("status.announce.by")
                    .replace("{attacker}", applier.getController().getEntity().getName());
        }
        hero.getController().sendMessage(
                LegacyComponentSerializer.legacyAmpersand().deserialize(raw.replace("{effect}", label)));
    }

    /**
     * The {@code messages.yml status.indicator.<id>} text for {@code effect} with {@code ms} as its
     * {@code {seconds}}; an effect with no fixed duration drops the seconds part.
     */
    public static String indicatorText(ActiveEffect effect, long ms) {
        String raw = GameConfigManager.getMessageString("status.indicator." + effect.id());
        if (effect.hasDuration()) {
            return raw.replace("{seconds}", String.format(Locale.ROOT, "%.1f", ms / 1000.0));
        }
        return raw.replaceAll("\\s*(?:&[0-9a-fk-orA-FK-OR])*\\{seconds}s?", "").trim();
    }

    public void removeFrom(Hero hero, Object source) {
        endMatching(hero, e -> e.source == source);
    }

    /** Ends every effect matching {@code predicate} with end feedback and without {@code onExpire}. */
    private void endMatching(Hero hero, Predicate<ActiveEffect> predicate) {
        List<ActiveEffect> removed = extractMatching(effects, predicate);
        if (removed.isEmpty()) return;
        if (effects.isEmpty()) ACTIVE_HEROES.remove(hero);
        syncModifiers(hero);
        playHeroEndFeedback(hero, removed);
    }

    /** Clears all active effects on {@code hero} without invoking {@code onExpire} callbacks or end feedback. */
    public void clear(Hero hero) {
        ACTIVE_HEROES.remove(hero);
        if (effects.isEmpty() && !moveLocked && !holdLocked
                && appliedSpeedEffects.isEmpty()
                && appliedGravityEffects.isEmpty()
                && appliedKnockbackEffects.isEmpty()) return;
        effects.clear();
        syncModifiers(hero);
    }

    /** Drives effect expiry, end/loop feedback, expiry callbacks, and per-tick hold locking from {@link Hero#tick()}. */
    public void tick(Hero hero) {
        if (effects.isEmpty()) return;

        long now = System.currentTimeMillis();
        List<ActiveEffect> ended = null;
        List<ActiveEffect> looped = null;
        List<Runnable> expiredCallbacks = null;
        boolean changed = false;

        Iterator<ActiveEffect> it = effects.iterator();
        while (it.hasNext()) {
            ActiveEffect e = it.next();
            if (e.expiresAtMs >= 0 && now >= e.expiresAtMs) {
                it.remove();
                changed = true;
                if (ended == null) ended = new ArrayList<>();
                ended.add(e);
                if (e.onExpire != null) {
                    if (expiredCallbacks == null) expiredCallbacks = new ArrayList<>();
                    expiredCallbacks.add(e.onExpire);
                }
            } else {
                e.ticksElapsed++;
                if (e.ticksElapsed % e.spec.feedback().loopIntervalTicks() == 0) {
                    if (looped == null) looped = new ArrayList<>();
                    looped.add(e);
                }
            }
        }

        if (changed) {
            if (effects.isEmpty()) ACTIVE_HEROES.remove(hero);
            syncModifiers(hero);
        }

        if (ended != null) {
            playHeroEndFeedback(hero, ended);
        }

        if (expiredCallbacks != null) {
            for (Runnable callback : expiredCallbacks) {
                if (!isHeroAliveForFeedback(hero)) break;
                callback.run();
            }
        }

        if (looped != null && isHeroAliveForFeedback(hero)) {
            Controller controller = hero.getController();
            Location loc = controller.getLocation();
            for (ActiveEffect e : looped) {
                if (e.applier() != hero && effects.contains(e)) {
                    playLoopFeedback(loc, controller, e);
                }
            }
        }

        enforceHeroHold(hero);
    }

    private static boolean isHeroAliveForFeedback(Hero hero) {
        if (hero.isEliminated() || hero.isRespawning()) return false;
        Controller c = hero.getController();
        return c != null && c.getEntity() != null && c.getEntity().isValid() && !c.getEntity().isDead();
    }

    private static void playHeroEndFeedback(Hero hero, List<ActiveEffect> removed) {
        if (!isHeroAliveForFeedback(hero)) return;
        Controller controller = hero.getController();
        Location loc = controller.getLocation();
        for (ActiveEffect e : removed) {
            if (e.applier() != hero) {
                playEndFeedback(loc, controller, e);
            }
        }
    }

    private static void playApplyFeedback(Location loc, @Nullable Controller controller, ActiveEffect effect) {
        Feedback fb = effect.spec.feedback();
        fb.applySound().play(loc, controller);
        fb.applyVisual().play(loc);
    }

    private static void playLoopFeedback(Location loc, @Nullable Controller controller, ActiveEffect effect) {
        Feedback fb = effect.spec.feedback();
        fb.loopSound().play(loc, controller);
        fb.loopVisual().play(loc);
    }

    private static void playEndFeedback(Location loc, @Nullable Controller controller, ActiveEffect effect) {
        Feedback fb = effect.spec.feedback();
        fb.endSound().play(loc, controller);
        fb.endVisual().play(loc);
    }

    private static List<ActiveEffect> extractMatching(List<ActiveEffect> list, Predicate<ActiveEffect> predicate) {
        List<ActiveEffect> removed = List.of();
        Iterator<ActiveEffect> it = list.iterator();
        while (it.hasNext()) {
            ActiveEffect e = it.next();
            if (predicate.test(e)) {
                it.remove();
                if (removed.isEmpty()) removed = new ArrayList<>();
                removed.add(e);
            }
        }
        return removed;
    }

    private void syncModifiers(Hero hero) {
        Controller controller = hero.getController();
        boolean shouldLockMove = blocks(Restriction.MOVE);
        if (shouldLockMove != moveLocked) {
            moveLocked = shouldLockMove;
            if (shouldLockMove) {
                hero.getAttributes().addWalkLock(controller, MOVE_MODIFIER_KEY);
                hero.getAttributes().addJumpStrengthMultiplier(controller, MOVE_MODIFIER_KEY, 0.0);
                if (controller instanceof BotController bot && bot.isNavigating()) {
                    bot.stopNavigation();
                }
            } else {
                hero.getAttributes().removeWalkLock(controller, MOVE_MODIFIER_KEY);
                hero.getAttributes().removeJumpStrengthModifier(controller, MOVE_MODIFIER_KEY);
            }
        }

        boolean shouldHold = isHeld();
        if (shouldHold != holdLocked) {
            holdLocked = shouldHold;
            if (shouldHold) {
                hero.getAttributes().addGravityMultiplier(controller, HOLD_MODIFIER_KEY, 0.0);
            } else {
                hero.getAttributes().removeGravityModifier(controller, HOLD_MODIFIER_KEY);
            }
        }

        Attributes attrs = hero.getAttributes();
        syncEffectMultipliers(appliedSpeedEffects, effects,
                e -> e.spec.speedMultiplier(),
                (key, mult) -> attrs.addSpeedMultiplier(controller, key, mult),
                key -> attrs.removeSpeedModifier(controller, key));
        syncEffectMultipliers(appliedGravityEffects, effects,
                e -> e.spec.gravityMultiplier(),
                (key, mult) -> attrs.addGravityMultiplier(controller, key, mult),
                key -> attrs.removeGravityModifier(controller, key));
        syncEffectMultipliers(appliedKnockbackEffects, effects,
                e -> e.spec.knockbackTakenMultiplier(),
                attrs::addKnockbackTakenMultiplier,
                attrs::removeKnockbackTakenModifier);
    }

    private static void syncEffectMultipliers(Set<ActiveEffect> applied,
                                              List<ActiveEffect> active,
                                              ToDoubleFunction<ActiveEffect> extractor,
                                              BiConsumer<Object, Double> add,
                                              Consumer<Object> remove) {
        Iterator<ActiveEffect> it = applied.iterator();
        while (it.hasNext()) {
            ActiveEffect old = it.next();
            if (!active.contains(old)) {
                it.remove();
                remove.accept(old);
            }
        }
        for (ActiveEffect e : active) {
            double mult = extractor.applyAsDouble(e);
            if (mult != 1.0 && applied.add(e)) {
                add.accept(e, mult);
            }
        }
    }

    private void enforceHeroHold(Hero hero) {
        ActiveEffect hold = firstHold(effects);
        if (hold == null) return;
        Controller controller = hero.getController();
        Vector velocity = holdVelocity(hold, controller.getLocation());
        if (velocity != null) {
            controller.setVelocity(velocity);
        } else {
            endMatching(hero, e -> e.spec.hold());
        }
    }

    private static void syncNonHeroHold(LivingEntity victim, List<ActiveEffect> list) {
        AttributeInstance gravity = Objects.requireNonNull(victim.getAttribute(Attribute.GRAVITY));
        boolean held = firstHold(list) != null;
        gravity.setBaseValue(held ? 0.0 : gravity.getDefaultValue());
        if (held) victim.setVelocity(new Vector(0, 0, 0));
    }

    private static void enforceNonHeroHold(LivingEntity victim, List<ActiveEffect> list) {
        ActiveEffect hold = firstHold(list);
        if (hold == null) return;
        Vector velocity = holdVelocity(hold, victim.getLocation());
        if (velocity != null) {
            victim.setVelocity(velocity);
        } else {
            endNonHeroMatching(victim, list, e -> e.spec.hold());
        }
    }

    /**
     * The velocity that keeps a held entity on {@code hold}'s anchor this tick: zero, or a pull back
     * for drift. Null when the entity is further than the hold's {@code hold_break_distance} from the
     * anchor (or in another world), which only a teleport can do in one tick, so the hold has ended.
     */
    private static @Nullable Vector holdVelocity(ActiveEffect hold, Location current) {
        if (Bukkit.getCurrentTick() - hold.appliedTick <= HOLD_SETTLE_TICKS) {
            hold.holdAnchor = current.clone();
            return new Vector();
        }
        Location anchor = hold.holdAnchor;
        if (!current.getWorld().equals(anchor.getWorld())) return null;
        Vector drift = anchor.toVector().subtract(current.toVector());
        double driftSq = drift.lengthSquared();
        double breakDistance = hold.spec.holdBreakDistance();
        if (driftSq > breakDistance * breakDistance) return null;
        return driftSq > HOLD_EPSILON_SQ ? drift.multiply(HOLD_PULL_PER_TICK) : new Vector();
    }

    /** Ends every non-hero effect matching {@code predicate} with end feedback and without {@code onExpire}. */
    private static void endNonHeroMatching(LivingEntity victim, List<ActiveEffect> list, Predicate<ActiveEffect> predicate) {
        List<ActiveEffect> removed = extractMatching(list, predicate);
        if (removed.isEmpty()) return;
        syncNonHeroHold(victim, list);
        if (!victim.isValid() || victim.isDead()) return;
        Location loc = victim.getLocation();
        for (ActiveEffect e : removed) {
            playEndFeedback(loc, null, e);
        }
    }

    private static @Nullable ActiveEffect firstHold(List<ActiveEffect> list) {
        for (ActiveEffect e : list) {
            if (e.spec.hold()) return e;
        }
        return null;
    }
}
