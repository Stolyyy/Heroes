package me.stolyy.heroes.ability.template;

import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.configuration.ConfigurationSection;

import java.util.Map;

/**
 * Generic mode-swap ability ({@code type: formswap}) that cycles a target {@link ProteanAbility}
 * slot. Can be bound to any passive activation ({@code SWAP}, {@code SNEAK}, {@code DROP}) or
 * active slot.
 */
public class FormSwap extends BaseAbility {
    private final String targetSlot;
    private final boolean reverseOnSneak;
    private final SoundEffect swapSound;

    private ProteanAbility target;

    public FormSwap(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.targetSlot = Configs.requireString(this.config, "target");
        this.reverseOnSneak = Configs.orTemplateBoolean(this.config, "reverse_on_sneak", "formswap.reverse_on_sneak");
        this.swapSound = SoundEffect.optional(this.config, "visuals.swap_sound");
    }

    @Override
    public void initialize(Hero hero) {
        Ability ability = ProteanAbility.resolveSlot(hero, targetSlot);
        if (!(ability instanceof ProteanAbility protean) || protean.getSelectMode() != ProteanAbility.SelectMode.SELECTED) {
            throw new IllegalStateException("FormSwap '" + getName() + "' target '" + targetSlot
                    + "' on hero '" + hero.getName() + "' must be a SELECTED ProteanAbility");
        }
        this.target = protean;
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !target.isSwapping() && target.canSwapForm(hero);
    }

    @Override
    public void perform(Hero hero) {
        int delta = (reverseOnSneak && hero.getController().isSneaking()) ? -1 : 1;
        BaseAbility active = target.cycleForm(hero, delta);
        swapSound.play(hero.getController().getLocation(), hero.getController());
        hero.getController().sendActionBar(
                GameConfigManager.getMessage("ability.form-swap", Map.of("form", active.getName())));
    }
}
