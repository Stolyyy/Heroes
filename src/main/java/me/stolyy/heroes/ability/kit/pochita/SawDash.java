package me.stolyy.heroes.ability.kit.pochita;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.kit.blade.DoubleSlashDash;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Pokita1's primary ({@code type: sawdash}): Pokita's dash on {@code ammo:} charges, one dash per press.
 * {@code cooldown} is the gap between the end of a dash and the next one. Cutting the same enemy again
 * within {@code double_slash_window} is a double slash.
 */
public class SawDash extends DoubleSlashDash {
    private final int doubleSlashWindowTicks;
    private final Map<UUID, Integer> firstHitTicks = new HashMap<>();

    public SawDash(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.doubleSlashWindowTicks = (int) Math.round(
                Configs.requireDouble(this.config, "double_slash_window") * Heroes.TICKS_PER_SECOND);
    }

    @Override
    public void perform(Hero hero) {
        super.perform(hero);
        hero.getController().getEntity().swingMainHand();
    }

    @Override
    protected void onDashEnd(Hero hero) {
        resolveCooldown(hero);
    }

    @Override
    protected boolean isDoubleSlash(LivingEntity victim) {
        int now = Bukkit.getCurrentTick();
        Integer firstHit = firstHitTicks.remove(victim.getUniqueId());
        if (firstHit != null && now - firstHit <= doubleSlashWindowTicks) return true;
        firstHitTicks.put(victim.getUniqueId(), now);
        return false;
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        firstHitTicks.clear();
        ammo.refill();
    }
}
