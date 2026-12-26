package me.stolyy.heroes.ability.kit.charkole;

import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.ability.template.Meteors;
import me.stolyy.heroes.ability.template.ShotSource;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Charkole ultimate ({@code type: minimeteors}): while active, every shot of his primary calls a
 * small meteor to where it lands. The faster fire comes from {@code modifiers:}. Works with any
 * primary that is a {@link ShotSource}. Shots fired in time still call one after the ult has ended,
 * but not after he dies.
 */
public class MiniMeteors extends ActiveAbility {
    private final Meteors meteors;
    private Volley volley = new Volley();

    public MiniMeteors(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        ConfigurationSection meteorSec = Configs.requireSection(this.config, "meteor");
        this.meteors = Meteors.withBlastSizedWarning(meteorSec, this, Configs.requireDouble(meteorSec, "ground_snap"));
    }

    @Override
    public void initialize(Hero hero) {
        super.initialize(hero);
        if (!(hero.getPrimaryAbility() instanceof ShotSource)) {
            throw new IllegalStateException("Ability '" + getName() + "' on hero '" + hero.getName()
                    + "' needs a primary whose shots land somewhere (a projectile or the flame lash)");
        }
    }

    @Override
    protected void onActivate(Hero hero) {
        Volley current = new Volley();
        volley = current;
        ((ShotSource) hero.getPrimaryAbility()).landings().listen(this, (owner, location, direction) -> {
            if (!current.calledOff) meteors.callDown(owner, location, direction);
        });
    }

    @Override
    protected void onDeactivate(Hero hero) {
        ((ShotSource) hero.getPrimaryAbility()).landings().stop(this);
    }

    @Override
    protected void onAlwaysTick(Hero hero) {
        meteors.tick();
    }

    /** Meteors already on their way still land while he is eliminated. */
    @Override
    public boolean isIndependent() { return true; }

    @Override
    protected void onActiveDeath(Hero hero) {
        volley.calledOff = true;
    }

    @Override
    protected void onActiveOwnerLost(Hero hero) {
        meteors.clear();
        if (meteors.hasStatus()) StatusEffects.removeAllFrom(this);
    }

    /** One activation, shared with the shots fired during it so his death can call them off. */
    private static final class Volley {
        private boolean calledOff = false;
    }
}
