package me.stolyy.heroes.ability.kit.bulk;

import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.ability.template.Shockwave;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;

public class BulkSlam extends Shockwave {
    private boolean doubleJumped = false;

    public BulkSlam(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
    }

    @Override
    public void onDoubleJump(Hero hero) {
        doubleJumped = true;
    }

    @Override
    public void onLand(Hero hero){
        if (!doubleJumped) return;
        doubleJumped = false;
        if (hero.findAbility(BulkSmash.class).map(BulkSmash::isActive).orElse(false)) return;
        execute(hero);
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        doubleJumped = false;
    }

    /** Fills until a landing after a double jump has the energy to slam. */
    @Override
    public me.stolyy.heroes.vfx.ui.PassiveHud passiveHud(me.stolyy.heroes.hero.Hero hero) {
        return me.stolyy.heroes.vfx.ui.PassiveHud.fromCooldown(me.stolyy.heroes.vfx.ui.PassiveHud.Icon.BULK_SLAM, getDisplayCooldown(hero), hero.getEnergy().getCurrentEnergy(), false);
    }
}
