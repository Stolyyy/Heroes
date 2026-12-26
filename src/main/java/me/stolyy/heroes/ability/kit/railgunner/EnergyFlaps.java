package me.stolyy.heroes.ability.kit.railgunner;

import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroStats;
import me.stolyy.heroes.hero.mechanics.DoubleJump;
import me.stolyy.heroes.hero.mechanics.Energy;
import me.stolyy.heroes.util.Configs;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Double jumps paid for with energy that only comes back on the ground ({@code mobility.type: energyflaps}):
 * {@code landing_energy} on touching down after a flap, then {@code ground_energy_per_tick} while standing.
 * Energy alone limits the flaps, so {@code max_jumps} has no effect. The hero's own
 * {@code energy.energy_per_tick} has to stay 0, because that regen also runs in the air.
 */
public class EnergyFlaps extends DoubleJump {
    private final float flapEnergyCost;
    private final float landingEnergy;
    private final float groundEnergyPerTick;

    public EnergyFlaps(HeroStats.JumpStats stats, ConfigurationSection config) {
        super(stats);
        this.flapEnergyCost = (float) Configs.requireDouble(config, "flap_energy_cost");
        this.landingEnergy = (float) Configs.requireDouble(config, "landing_energy");
        this.groundEnergyPerTick = (float) Configs.requireDouble(config, "ground_energy_per_tick");
    }

    @Override
    public boolean canJump(Hero hero) {
        return !areJumpsBlocked() && hero.getEnergy().getCurrentEnergy() >= flapEnergyCost;
    }

    @Override
    protected void payCost(Hero hero) {
        super.payCost(hero);
        hero.getEnergy().tryConsume(hero.getController(), flapEnergyCost);
    }

    @Override
    public void onLand(Hero hero) {
        // This runs on every move made on the ground, not only on touchdown. jumpsUsed is back to 0 after the
        // first one, which also keeps a plain hop from paying out.
        if (jumpsUsed > 0) hero.getEnergy().changeEnergy(landingEnergy);
        super.onLand(hero);
    }

    @Override
    public void tick(Hero hero) {
        if (hero.isRespawning() || !hero.getController().isOnGround()) return;
        Energy energy = hero.getEnergy();
        if (energy.canRegen()) energy.changeEnergy(groundEnergyPerTick);
    }

    /** Energy is otherwise kept through a respawn, so falling with none left would cost him his next life's flaps. */
    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        resetJumps();
        hero.getEnergy().setEnergy(hero.getBaseStats().energy().startingEnergy());
    }
}
