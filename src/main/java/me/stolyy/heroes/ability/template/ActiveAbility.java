package me.stolyy.heroes.ability.template;

import me.stolyy.heroes.ability.StatTarget;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Template for timed active-phase abilities (ults/buffs whose effect runs until
 * {@code cooldown.isInUse()} ends, death, or owner loss). Supports declarative {@code modifiers:}
 * and temporary {@code active_skin:} swaps directly in YAML (usable standalone as {@code type: buff}
 * or subclassed for hybrid ults). Guarantees symmetric activation and single-shot deactivation
 * across timeout, death, and teardown.
 */
public class ActiveAbility extends BaseAbility {
    protected final SoundEffect activationSound;
    protected final VisualEffect auraVisual;
    protected final int auraIntervalTicks;
    private final List<StatTarget.Modifier> modifiers;
    private final @Nullable String activeSkinId;

    private boolean active = false;
    private int auraTicks = 0;
    private @Nullable HeroSkin originalSkin;

    public ActiveAbility(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.activationSound = SoundEffect.optional(this.config, "visuals.activation_sound");
        this.auraVisual = VisualEffect.optional(this.config, "visuals.aura_visual");
        this.auraIntervalTicks = Configs.orTemplateInt(this.config, "visuals.aura_interval", "active.aura_interval");
        this.modifiers = this.config.contains("modifiers")
                ? StatTarget.parseList(this.config, "modifiers", "Ability '" + name + "'")
                : List.of();
        this.activeSkinId = this.config.contains("active_skin")
                ? Configs.requireString(this.config, "active_skin")
                : null;
    }

    @Override
    public void initialize(Hero hero) {
        if (activeSkinId != null && CosmeticManager.getSkinById(hero, activeSkinId) == null) {
            throw new IllegalStateException("Unknown active_skin '" + activeSkinId + "' on ability '"
                    + getName() + "' for hero '" + hero.getName() + "'");
        }
    }

    public boolean isActive() {
        return active;
    }

    /** Fails loudly when a stale live YML still declares a key replaced in 4.0.1b. */
    protected final void rejectLegacyKey(String legacyKey, String replacement) {
        if (this.config.contains(legacyKey)) {
            throw new IllegalStateException("Ability '" + getName() + "' has removed key '"
                    + legacyKey + "'; replace it with " + replacement + ".");
        }
    }

    @Override
    public final void perform(Hero hero) {
        active = true;
        auraTicks = 0;
        activationSound.play(hero.getController());
        for (StatTarget.Modifier modifier : modifiers) {
            modifier.apply(hero, this);
        }
        if (activeSkinId != null) {
            // A skin can have its own form for this ability ("<active_skin>_<skin id>", e.g. ult_masterskin). Without
            // one, default and masterskin share the plain form; any other skin (a shard skin) keeps its own look.
            String current = hero.getSkin().getId();
            HeroSkin perSkin = CosmeticManager.getSkinById(hero, activeSkinId + "_" + current);
            boolean base = current.equalsIgnoreCase("default") || current.equalsIgnoreCase("masterskin");
            HeroSkin activeSkin = perSkin != null ? perSkin : base ? CosmeticManager.getSkinById(hero, activeSkinId) : hero.getSkin();
            if (activeSkin == null) {
                throw new IllegalStateException("Unknown active_skin '" + activeSkinId + "' on ability '"
                        + getName() + "' for hero '" + hero.getName() + "'");
            }
            originalSkin = hero.getSkin();
            hero.setSkin(activeSkin);
            CosmeticManager.applyCurrentSkin(hero.getController(), hero);
        }
        onActivate(hero);
    }

    @Override
    protected final void onTick(Hero hero) {
        if (active) {
            if (!cooldown.isInUse()) {
                onActiveExpired(hero);
                deactivate(hero);
            } else {
                if (++auraTicks >= auraIntervalTicks) {
                    auraTicks = 0;
                    auraVisual.play(hero.getController().getLocation().add(0, 1, 0), hero.getSkin().getId());
                }
                onActiveTick(hero);
            }
        }
        onAlwaysTick(hero);
    }

    protected final void deactivateNow(Hero hero) {
        if (!active) return;
        if (cooldown.isInUse()) cooldown.reset();
        deactivate(hero);
    }

    private void deactivate(Hero hero) {
        if (!active) return;
        active = false;
        auraTicks = 0;
        onDeactivate(hero);
        for (StatTarget.Modifier modifier : modifiers) {
            modifier.remove(hero, this);
        }
        if (originalSkin != null) {
            hero.setSkin(originalSkin);
            originalSkin = null;
            CosmeticManager.applyCurrentSkin(hero.getController(), hero);
        }
    }

    @Override
    public final void onDeath(Hero hero) {
        super.onDeath(hero);
        deactivate(hero);
        onActiveDeath(hero);
    }

    @Override
    public final void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        deactivate(hero);
        onActiveOwnerLost(hero);
    }

    protected void onActivate(Hero hero) {}
    protected void onDeactivate(Hero hero) {}
    protected void onActiveTick(Hero hero) {}
    protected void onAlwaysTick(Hero hero) {}
    protected void onActiveExpired(Hero hero) {}
    protected void onActiveDeath(Hero hero) {}
    protected void onActiveOwnerLost(Hero hero) {}
}
