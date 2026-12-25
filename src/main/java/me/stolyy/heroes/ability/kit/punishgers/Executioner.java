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

    private @Nullable PunishgersWeapon weapon;
    private @Nullable PunishgersMinigun minigun;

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
        this.minigun = hero.findAbility(PunishgersMinigun.class).orElse(null);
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
        if (minigun != null) {
            minigun.setUnlimitedAmmo(true);
            minigun.setPenaltyDisabled(hero, true);
            minigun.addCooldownMultiplier(this, fireRateMultiplier);
            if (ultItemSkin != null) {
                minigun.setHeldModelSkinOverride(hero, ultItemSkin);
            }
        }
    }

    @Override
    protected void onActiveExpired(Hero hero) {
        if (weapon != null) weapon.drainClips(hero);
        if (minigun != null) minigun.drainClip(hero);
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
        if (minigun != null) {
            minigun.setUnlimitedAmmo(false);
            minigun.setPenaltyDisabled(hero, false);
            minigun.removeCooldownModifier(this);
            if (ultItemSkin != null) {
                minigun.setHeldModelSkinOverride(hero, null);
            }
        }
    }
}
