package me.stolyy.heroes.ability.kit.crossbone;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import net.kyori.adventure.text.Component;
import org.bukkit.configuration.ConfigurationSection;

import java.util.List;
import java.util.Map;

/**
 * Crossbone's arrow pool passive ({@code type: quiver}).
 * Regenerates arrows at all times except while the crossbow is being drawn, so a loaded shot can
 * be held while the pool refills behind it (up to {@code max_arrows} loaded plus {@code max_arrows}
 * banked). Persists arrow count and regen across death/respawn, and drives the XP level + progress
 * bar HUD.
 */
public class Quiver extends BaseAbility {
    private final int maxArrows;
    private final int startingArrows;
    private final long regenMs;

    private int arrows;
    private long regenAccumMs = 0L;
    private CrossboneCrossbow crossbow;

    public Quiver(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.maxArrows = Configs.requireInt(this.config, "max_arrows");
        this.startingArrows = Configs.requireInt(this.config, "starting_arrows");
        this.regenMs = Math.round(Configs.requireDouble(this.config, "regen_seconds") * 1000.0);
        if (this.maxArrows <= 0 || this.regenMs <= 0) {
            throw new IllegalStateException("Quiver requires max_arrows > 0 and regen_seconds > 0");
        }
        this.arrows = Math.max(0, Math.min(maxArrows, startingArrows));
    }

    @Override
    public void initialize(Hero hero) {
        hero.getEnergy().suppressDisplay(true);
        this.crossbow = hero.findAbility(CrossboneCrossbow.class)
                .orElseThrow(() -> new IllegalStateException(
                        "Quiver on hero '" + hero.getName() + "' requires a CrossboneCrossbow primary"));
    }

    public int getArrows() {
        return arrows;
    }

    public int getMaxArrows() {
        return maxArrows;
    }

    public int consumeAll() {
        int taken = arrows;
        if (taken > 0) {
            arrows = 0;
            regenAccumMs = 0L;
        }
        return taken;
    }

    public boolean consume(int count) {
        if (count <= 0) return true;
        if (arrows < count) return false;
        arrows -= count;
        if (arrows < maxArrows && regenAccumMs >= regenMs) {
            regenAccumMs = 0L;
        }
        return true;
    }

    /**
     * Returns previously committed arrows (e.g. unloading a Barrage or dying while loaded). The pool
     * may have refilled while the shot was held, so anything above {@code max_arrows} is dropped.
     */
    public void refund(int count) {
        if (count <= 0) return;
        arrows = Math.min(maxArrows, arrows + count);
        if (arrows >= maxArrows) {
            regenAccumMs = 0L;
        }
    }

    @Override
    protected void onTick(Hero hero) {
        if (hero.isEliminated()) return;

        // Paused only for the draw itself; a loaded crossbow keeps regenerating.
        boolean canRegen = arrows < maxArrows && !crossbow.isLoading(hero);
        if (canRegen) {
            regenAccumMs += Heroes.MS_PER_TICK;
            while (regenAccumMs >= regenMs && arrows < maxArrows) {
                regenAccumMs -= regenMs;
                arrows++;
            }
            if (arrows >= maxArrows) {
                regenAccumMs = 0L;
            }
        }

        Controller controller = hero.getController();
        if (controller != null) {
            float progress = arrows >= maxArrows ? 1.0f : (float) regenAccumMs / (float) regenMs;
            controller.updateEnergyDisplay(progress, arrows);
        }
    }

    @Override
    public void perform(Hero hero) {}

    @Override
    public void onDeath(Hero hero) {
        // X4: keep Quiver arrow count and regen progress across death/respawn.
        super.onDeath(hero);
    }

    @Override
    public List<Component> passiveCardExtras(Controller controller) {
        return List.of(GameConfigManager.getMessage("ability.crossbone.quiver-card",
                Map.of("max", String.valueOf(maxArrows),
                        "regen", String.format("%.1f", regenMs / 1000.0))));
    }
}
