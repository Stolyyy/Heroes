package me.stolyy.heroes.ability.kit.sato;

import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Sato's ultimate ({@code type: foureyes}): inherits cooldown multipliers from {@link ActiveAbility}'s
 * {@code modifiers:} block and exposes Sato-specific empowered orb radius and wall-piercing, read at
 * spawn time by Bloo, Radd and Blurple.
 */
public class FourEyes extends ActiveAbility {
    private final double orbRadius;
    private final boolean orbsPierceWalls;

    public FourEyes(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.orbRadius = Configs.requireDouble(this.config, "orb_radius");
        this.orbsPierceWalls = Configs.requireBoolean(this.config, "orbs_pierce_walls");
    }

    public double getOrbRadius() { return orbRadius; }
    public boolean orbsPierceWalls() { return orbsPierceWalls; }
}
