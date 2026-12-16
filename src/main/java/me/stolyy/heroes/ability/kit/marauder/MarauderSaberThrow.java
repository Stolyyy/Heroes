package me.stolyy.heroes.ability.kit.marauder;

import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;

public class MarauderSaberThrow extends Projectile {
    private ProjectileInstance activeSaber;

    public MarauderSaberThrow(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
    }

    @Override
    protected boolean canRecast(Hero hero) {
        return activeSaber != null && !activeSaber.isReturning();
    }

    @Override
    protected boolean tryRecast(Hero hero) {
        if (activeSaber != null && !activeSaber.isReturning()) {
            activeSaber.startReturn();
            return true;
        }
        return false;
    }

    @Override
    protected ProjectileInstance createInstance(Hero hero, Location start, ShotParams shot) {
        activeSaber = new SaberInstance(hero, start, shot);
        return activeSaber;
    }

    @Override
    protected void onInstanceEnded(Hero hero, ProjectileInstance instance) {
        if (instance == activeSaber) {
            activeSaber = null;
        }
    }

    private class SaberInstance extends ProjectileInstance {
        SaberInstance(Hero hero, Location start, ShotParams shot) {
            super(hero, start, shot);
        }

        @Override
        protected boolean returnPiercesWalls() {
            return true;
        }
    }

    /**
     * Saber always lit, with his energy as the number: gold while the energy can pay for anything
     * (Lightning, Grip, a throw), grey when there's nothing it can be spent on yet.
     */
    @Override
    public me.stolyy.heroes.vfx.ui.PassiveHud passiveHud(me.stolyy.heroes.hero.Hero hero) {
        float energy = hero.getEnergy().getCurrentEnergy();
        int whole = (int) Math.floor(energy + 1e-3f);
        boolean canSpend = false;
        for (me.stolyy.heroes.ability.Ability ability : hero.getAbilities()) {
            me.stolyy.heroes.ability.Cooldown cd = ability.getDisplayCooldown(hero);
            if (cd != null && cd.getEnergyCost() > 0 && cd.isReady(whole)) { canSpend = true; break; }
        }
        return new me.stolyy.heroes.vfx.ui.PassiveHud(me.stolyy.heroes.vfx.ui.PassiveHud.Icon.SABER,
                canSpend ? 1f : 0f, whole, 1, true);
    }
}
