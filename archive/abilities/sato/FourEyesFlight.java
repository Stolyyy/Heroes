// Four Eyes as flight plus Blurple fire, replaced by seeking orbs on 2027-01-01 (Will: "not a good concept").
package me.stolyy.heroes.ability.kit.sato;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.Cooldown;
import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import org.bukkit.configuration.ConfigurationSection;

import java.util.List;

/**
 * Sato's ultimate ({@code type: foureyes}): for {@code active_duration} he flies (see
 * {@link SatoMobility}) and his primary key fires Blurples, one every {@code blurple_cooldown}
 * seconds. Bloo and Radd cannot be cast meanwhile and come back shortly after it ends.
 */
public class FourEyes extends ActiveAbility {
    private final SatoMobility.FlightSpec flight;
    private final Cooldown blurpleCooldown;
    private final double endCooldownMult;

    public FourEyes(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        double flySpeed = Configs.requireDouble(this.config, "fly_speed");
        if (!(flySpeed > 0 && flySpeed <= 1)) {
            throw new IllegalStateException("FourEyes fly_speed must be above 0 and at most 1, got " + flySpeed);
        }
        this.flight = new SatoMobility.FlightSpec((float) flySpeed,
                Configs.requireDouble(this.config, "takeoff_speed"),
                (int) Math.round(Configs.requireDouble(this.config, "knockback_flight_pause_ms") / Heroes.MS_PER_TICK));
        this.blurpleCooldown = new Cooldown((long) (Configs.requireDouble(this.config, "blurple_cooldown") * 1000), 0, 0);
        this.endCooldownMult = Configs.requireDouble(this.config, "end_cooldown_mult");
        if (!(endCooldownMult >= 0 && endCooldownMult <= 1)) {
            throw new IllegalStateException("FourEyes end_cooldown_mult must be 0 to 1, got " + endCooldownMult);
        }
    }

    Cooldown blurpleCooldown() { return blurpleCooldown; }

    boolean isBlurpleReady() { return blurpleCooldown.isReady(0); }

    void fireBlurple(Hero hero) {
        blurpleCooldown.start();
        hero.requireAbility(Combinatorics.class).fireBlurple(hero);
    }

    @Override
    public List<Cooldown> getAllCooldowns() {
        return List.of(getCooldownObject(), blurpleCooldown);
    }

    @Override
    protected void onActivate(Hero hero) {
        blurpleCooldown.forceReady();
        SatoMobility.of(hero).startFlight(hero, flight);
    }

    @Override
    protected void onDeactivate(Hero hero) {
        SatoMobility.of(hero).endFlight(hero);
        hero.requireAbility(Bloo.class).startPartialCooldown(hero, endCooldownMult);
        hero.requireAbility(Radd.class).startPartialCooldown(hero, endCooldownMult);
    }
}
