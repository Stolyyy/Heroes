package me.stolyy.heroes.ability.kit.pochita;

import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Pochita's ultimate: declarative stat buffs and {@code active_skin} are handled by
 * {@link ActiveAbility}; this subclass keeps the primary cooldown instantly refreshed while active.
 */
public class HeroOfHell extends ActiveAbility {
    public HeroOfHell(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
    }

    @Override
    protected void onActiveTick(Hero hero) {
        if (hero.getPrimaryAbility() != null) {
            var primaryCd = hero.getPrimaryAbility().getCooldownObject();
            if (!primaryCd.isInUse()) primaryCd.reduceCooldown(primaryCd.getCooldownDuration());
        }
    }
}
