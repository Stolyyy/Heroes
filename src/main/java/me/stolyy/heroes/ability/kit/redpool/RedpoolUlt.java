package me.stolyy.heroes.ability.kit.redpool;

import me.stolyy.heroes.ability.template.ProteanAbility;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Redpool's ult slot ({@code type: redpoolult}): a {@code FOLLOW} {@link ProteanAbility} over
 * {@link NotDeadYet} and {@link Kebab} whose shared cooldown stays in use while the cast ult winds
 * up and runs, so hits landed mid-ult do not charge the next one and the cooldown starts when the
 * ult ends.
 */
public class RedpoolUlt extends ProteanAbility {
    public RedpoolUlt(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
    }

    @Override
    protected boolean holdsCooldownThroughForm() {
        return true;
    }
}
