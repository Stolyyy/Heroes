package me.stolyy.heroes.ability.kit.deadpool;

import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

/**
 * The Bag of Tricks cake: Cake Monster's cake, thrown. Like his Good Baker passive, landing it pays off -
 * a cake that hits someone instantly resets the Bag of Tricks.
 */
public class BagCake extends Projectile {
    public BagCake(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
    }

    @Override
    protected void onImpact(Hero hero, Location location, @Nullable LivingEntity victim, ImpactCause cause) {
        super.onImpact(hero, location, victim, cause);
        if (cause == ImpactCause.HIT && victim != null) {
            hero.findAbility(BagOfTricks.class).ifPresent(bag -> bag.cakeLanded(hero));
        }
    }
}
