package me.stolyy.heroes.ability.kit.sato;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroStats;
import me.stolyy.heroes.hero.mechanics.DoubleJump;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.util.Vector;

/**
 * Sato's mobility ({@code mobility.type: satoflight}): replaces double jumps with brief creative
 * flight gated by an upfront energy cost. Energy regen pauses while flying, duration is snapshotted
 * on takeoff (doubled when started during {@link FourEyes}), and taking damage/knockback, landing,
 * toggling off, or status restrictions immediately end flight and restore vanilla fly speed.
 */
public class SatoFlight extends DoubleJump {
    private static final float VANILLA_FLY_SPEED = 0.1f;

    private final int energyCost;
    private final int baseDurationTicks;
    private final float flySpeed;
    private final int loopSoundInterval;
    private final SoundEffect startSound;
    private final SoundEffect endSound;
    private final SoundEffect loopSound;
    private final VisualEffect flightVisual;

    private boolean flying = false;
    private int ticksRemaining = 0;
    private int elapsedTicks = 0;
    private int loopSoundTicks = 0;

    public SatoFlight(HeroStats.JumpStats stats, ConfigurationSection config) {
        super(stats);
        this.energyCost = Configs.requireInt(config, "energy_cost");
        double durationSec = Configs.requireDouble(config, "duration");
        if (!Double.isFinite(durationSec) || durationSec <= 0) {
            throw new IllegalStateException("SatoFlight duration must be > 0, got " + durationSec);
        }
        this.baseDurationTicks = Math.max(1, (int) Math.round(durationSec * (1000.0 / Heroes.MS_PER_TICK)));
        this.flySpeed = (float) Configs.requireDouble(config, "fly_speed");
        this.loopSoundInterval = Configs.requireInt(config, "loop_sound_interval");
        this.startSound = SoundEffect.optional(config, "visuals.start_sound");
        this.endSound = SoundEffect.optional(config, "visuals.end_sound");
        this.loopSound = SoundEffect.optional(config, "visuals.loop_sound");
        this.flightVisual = VisualEffect.optional(config, "visuals.flight_visual");
    }

    private boolean canStartFlight(Hero hero) {
        if (flying) return false;
        if (hero.isRespawning() || hero.isEliminated()) return false;
        if (hero.status().blocks(StatusEffects.Restriction.JUMP)
                || hero.status().blocks(StatusEffects.Restriction.MOVE)) {
            return false;
        }
        return hero.getEnergy().getCurrentEnergy() >= energyCost;
    }

    @Override
    public boolean canJump(Hero hero) {
        // Must stay true while flying so MovementListener.onPlayerMove never strips allowFlight mid-flight.
        return flying || canStartFlight(hero);
    }

    @Override
    protected boolean executeJump(Hero hero) {
        // Sato has no double jumps; flight starts strictly through onToggleFlight.
        return false;
    }

    @Override
    public void onToggleFlight(Hero hero, PlayerToggleFlightEvent event) {
        Controller controller = hero.getController();
        if (controller == null) {
            event.setCancelled(true);
            return;
        }

        if (event.isFlying()) {
            if (!canStartFlight(hero) || !hero.getEnergy().tryConsume(controller, energyCost)) {
                event.setCancelled(true);
                controller.setFlying(false);
                controller.setAllowFlight(false);
                return;
            }
            flying = true;
            elapsedTicks = 0;
            loopSoundTicks = 0;
            // Snapshot duration at takeoff so a flight begun during Four Eyes keeps its full 2.0s.
            ticksRemaining = hero.findAbility(FourEyes.class)
                    .filter(FourEyes::isActive)
                    .map(FourEyes::getFlightDurationTicks)
                    .orElse(baseDurationTicks);
            hero.getEnergy().blockRegen(this);
            controller.setFlySpeed(flySpeed);
            startSound.play(controller.getLocation(), controller);
        } else {
            endFlight(hero, false);
        }
    }

    @Override
    public void tick(Hero hero) {
        Controller controller = hero.getController();
        if (controller == null) return;

        if (flying) {
            elapsedTicks++;
            boolean blocked = hero.isRespawning() || hero.isEliminated()
                    || hero.status().blocks(StatusEffects.Restriction.JUMP)
                    || hero.status().blocks(StatusEffects.Restriction.MOVE);
            boolean clientDropped = elapsedTicks >= 2 && !controller.isFlying();

            if (blocked || clientDropped || --ticksRemaining <= 0) {
                endFlight(hero, true);
            } else {
                flightVisual.play(controller.getLocation(), hero.getSkin().getId());
                if (loopSoundInterval > 0 && ++loopSoundTicks >= loopSoundInterval) {
                    loopSoundTicks = 0;
                    loopSound.play(controller.getLocation(), controller);
                }
            }
        }

        syncAllowFlight(controller, flying || canStartFlight(hero));
    }

    @Override
    public void onLand(Hero hero) {
        resetJumps();
        if (flying) {
            endFlight(hero, true);
        }
        Controller controller = hero.getController();
        if (controller != null) {
            syncAllowFlight(controller, canStartFlight(hero));
        }
    }

    @Override
    public void onDamageTaken(Hero hero, Entity source, double amount) {
        if (flying && amount > 0) {
            endFlight(hero, true);
        }
    }

    @Override
    public void onKnockbackTaken(Hero hero, Entity source, Vector knockback) {
        if (flying && knockback != null && knockback.lengthSquared() > 1e-6) {
            endFlight(hero, true);
        }
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        teardown(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        teardown(hero);
    }

    private void endFlight(Hero hero, boolean forceClientOff) {
        if (!flying) return;
        flying = false;
        ticksRemaining = 0;
        elapsedTicks = 0;
        loopSoundTicks = 0;
        hero.getEnergy().unblockRegen(this);

        Controller controller = hero.getController();
        if (controller != null) {
            if (forceClientOff) {
                controller.setFlying(false);
            }
            controller.setFlySpeed(VANILLA_FLY_SPEED);
            syncAllowFlight(controller, canStartFlight(hero));
            endSound.play(controller.getLocation(), controller);
        }
    }

    private static void syncAllowFlight(Controller controller, boolean desired) {
        if (controller.getAllowFlight() != desired) {
            controller.setAllowFlight(desired);
        }
    }

    private void teardown(Hero hero) {
        flying = false;
        ticksRemaining = 0;
        elapsedTicks = 0;
        loopSoundTicks = 0;
        hero.getEnergy().unblockRegen(this);

        Controller controller = hero.getController();
        if (controller != null) {
            controller.setFlying(false);
            controller.setAllowFlight(false);
            controller.setFlySpeed(VANILLA_FLY_SPEED);
        }
    }
}
