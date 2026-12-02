package me.stolyy.heroes.ability.kit.sato;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Sato's ultimate ({@code type: foureyes}): inherits cooldown multipliers from {@link ActiveAbility}'s
 * {@code modifiers:} block and exposes Sato-specific empowered orb radius, wall-piercing, and flight
 * duration read at spawn/activation time by Bloo, Radd, Blurple, and Flight.
 */
public class FourEyes extends ActiveAbility {
    private final double orbRadius;
    private final boolean orbsPierceWalls;
    private final int flightDurationTicks;

    public FourEyes(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.orbRadius = Configs.requireDouble(this.config, "orb_radius");
        this.orbsPierceWalls = Configs.requireBoolean(this.config, "orbs_pierce_walls");
        double flightSec = Configs.requireDouble(this.config, "flight_duration");
        if (!Double.isFinite(flightSec) || flightSec <= 0) {
            throw new IllegalStateException("FourEyes flight_duration must be > 0, got " + flightSec);
        }
        this.flightDurationTicks = Math.max(1, (int) Math.round(flightSec * (1000.0 / Heroes.MS_PER_TICK)));
    }

    public double getOrbRadius() { return orbRadius; }
    public boolean orbsPierceWalls() { return orbsPierceWalls; }
    public int getFlightDurationTicks() { return flightDurationTicks; }
}
