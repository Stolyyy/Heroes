package me.stolyy.heroes.ability.kit.sato;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Sato's drop passive ({@code type: satorelease}, {@code activation: DROP}): releases guiding on
 * the currently guided orb, multiplying its remaining velocity by {@code release_speed_mult}
 * ({@code 0.0} parks the orb in place; {@code 1.0} lets it coast in its last direction).
 */
public class SatoRelease extends BaseAbility {
    private final double releaseSpeedMult;
    private final SoundEffect releaseSound;

    public SatoRelease(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.releaseSpeedMult = Configs.requireDouble(this.config, "release_speed_mult");
        if (!Double.isFinite(this.releaseSpeedMult) || this.releaseSpeedMult < 0) {
            throw new IllegalStateException("SatoRelease release_speed_mult must be >= 0, got " + releaseSpeedMult);
        }
        this.releaseSound = SoundEffect.optional(this.config, "visuals.release_sound");
    }

    @Override
    public void perform(Hero hero) {
        Combinatorics combo = hero.findAbility(Combinatorics.class).orElse(null);
        if (combo == null) return;
        if (combo.releaseGuidedOrb(releaseSpeedMult)) {
            releaseSound.play(hero.getController().getLocation(), hero.getController());
        }
    }
}
