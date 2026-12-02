package me.stolyy.heroes.ability.kit.punishgers;

import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;

public class Executioner extends ActiveAbility {
    private final double fireRateMultiplier;
    private final @Nullable String ultItemSkin;

    private PunishgersWeapon weapon;

    public Executioner(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        rejectLegacyKey("grenade_cooldown_multiplier", "'modifiers:' (SECONDARY_COOLDOWN mult)");
        this.fireRateMultiplier = Configs.requireDouble(this.config, "fire_rate_multiplier");
        this.ultItemSkin = this.config.contains("ult_item_skin")
                ? Configs.requireString(this.config, "ult_item_skin")
                : null;
    }

    @Override
    public void initialize(Hero hero) {
        super.initialize(hero);
        this.weapon = hero.findAbility(PunishgersWeapon.class).orElse(null);
    }

    @Override
    protected void onActivate(Hero hero) {
        if (weapon != null) {
            weapon.setUnlimitedAmmo(true);
            weapon.setPenaltyDisabled(hero, true);
            weapon.addCooldownMultiplier(this, fireRateMultiplier);
            if (ultItemSkin != null) {
                weapon.setHeldModelSkinOverride(hero, ultItemSkin);
            }
        }
    }

    @Override
    protected void onActiveExpired(Hero hero) {
        if (weapon != null) weapon.drainClips(hero);
    }

    @Override
    protected void onDeactivate(Hero hero) {
        if (weapon != null) {
            weapon.setUnlimitedAmmo(false);
            weapon.setPenaltyDisabled(hero, false);
            weapon.removeCooldownModifier(this);
            if (ultItemSkin != null) {
                weapon.setHeldModelSkinOverride(hero, null);
            }
        }
    }
}
