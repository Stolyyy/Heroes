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
        rejectLegacyKey("hell_skin", "'active_skin'");
        rejectLegacyKey("damage_taken_multiplier", "'modifiers:' (DAMAGE_TAKEN mult)");
        rejectLegacyKey("damage_dealt_multiplier", "'modifiers:' (DAMAGE_DEALT mult)");
        rejectLegacyKey("energy_regen_multiplier", "'modifiers:' (ENERGY_REGEN_PER_SECOND mult)");
    }

    @Override
    protected void onActiveTick(Hero hero) {
        if (hero.getPrimaryAbility() != null) {
            var primaryCd = hero.getPrimaryAbility().getCooldownObject();
            if (!primaryCd.isInUse()) primaryCd.reduceCooldown(primaryCd.getCooldownDuration());
        }
    }
}
