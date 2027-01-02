package me.stolyy.heroes.ability.kit.flush;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

/**
 * Flush's Ultimate ({@code type: afterimageult}): for {@code active_duration}, every
 * {@link LightningBlitz}, {@link LightningDash} or {@link Flurry} Flush casts spawns a visible speed-clone at the cast
 * position that repeats that exact ability {@code echo_delay_ticks} (default 10 = 0.5s) later.
 */
public class AfterimageUlt extends ActiveAbility {
    private static final class PendingEcho {
        final Runnable fire;
        int delayTicks;

        PendingEcho(int delayTicks, Runnable fire) {
            this.delayTicks = delayTicks;
            this.fire = fire;
        }
    }

    private final int echoDelayTicks;
    private final double echoDamageMult;
    private final SoundEffect echoSound;
    private final List<PendingEcho> pending = new ArrayList<>();
    private boolean mirror;

    public AfterimageUlt(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.echoDelayTicks = Math.max(1, (int) Math.round(Configs.requireDouble(this.config, "echo_delay") * Heroes.TICKS_PER_SECOND));
        this.echoDamageMult = Configs.requireDouble(this.config, "echo_damage_mult");
        this.echoSound = SoundEffect.optional(this.config, "visuals.echo_sound");
    }

    void recordBlitz(Hero hero, Location feet, Location eye, Vector dir, double range, boolean dashAfter) {
        Location savedFeet = feet.clone();
        Location savedEye = eye.clone();
        Vector savedDir = dir.clone();
        mirror = !mirror;
        Afterimage.spawnAt(hero, savedFeet, echoDelayTicks + 6, mirror, 12);
        pending.add(new PendingEcho(echoDelayTicks, () -> {
            if (hero.getController() == null || hero.isEliminated()) return;
            echoSound.play(savedEye);
            hero.findAbility(LightningBlitz.class).ifPresent(blitz ->
                    blitz.fireEcho(hero, savedFeet, savedEye, savedDir, range, dashAfter, echoDamageMult));
        }));
    }

    /** Repeats a {@link LightningDash} from {@code feet} to {@code end}, both feet positions, once it is over. */
    void recordDash(Hero hero, Location feet, Location end) {
        mirror = !mirror;
        Afterimage.spawnAt(hero, feet, echoDelayTicks + 6, mirror, 12);
        pending.add(new PendingEcho(echoDelayTicks, () -> {
            if (hero.getController() == null || hero.isEliminated()) return;
            echoSound.play(feet);
            hero.requireAbility(LightningDash.class).fireEcho(hero, feet, end, echoDamageMult);
        }));
    }

    void recordFlurry(Hero hero, Location feet, Location eye, Vector dir) {
        Location savedFeet = feet.clone();
        Location savedEye = eye.clone();
        Vector savedDir = dir.clone();
        mirror = !mirror;
        Afterimage.spawnAt(hero, savedFeet, echoDelayTicks + 14, mirror, 14);
        pending.add(new PendingEcho(echoDelayTicks, () -> {
            if (hero.getController() == null || hero.isEliminated()) return;
            echoSound.play(savedEye);
            hero.findAbility(Flurry.class).ifPresent(flurry ->
                    flurry.fireEcho(hero, savedEye, savedDir, echoDamageMult));
        }));
    }

    @Override
    protected void onAlwaysTick(Hero hero) {
        if (pending.isEmpty()) return;
        for (PendingEcho echo : new ArrayList<>(pending)) {
            if (--echo.delayTicks <= 0) {
                pending.remove(echo);
                echo.fire.run();
            }
        }
    }

    @Override
    protected void onActiveOwnerLost(Hero hero) {
        pending.clear();
        Afterimage.clearFor(hero);
    }
}
