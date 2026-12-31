package me.stolyy.heroes.ability.kit.greenhood;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.Armable;
import me.stolyy.heroes.ability.template.Aoe;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Green Hood's ultimate ({@code type: thunderarrow}): arms {@code shots} (default 1) lightning-charged
 * arrow for {@code armed_window} seconds. Impact calls down multiple lightning bolts and leaves a
 * lingering shock zone for {@code linger_ticks} so each enemy touched is hit once with AoE damage,
 * knockback, and the trap/paralyze status.
 */
public class ThunderArrow extends BaseAbility implements ArmedShot {
    private static final class LingerZone {
        final Location center;
        final Vector dir;
        final Set<UUID> hitVictims = new HashSet<>();
        final Map<UUID, Long> worldTargetHistory = new HashMap<>();
        int ticksLeft;
        int tickCounter;

        LingerZone(Location center, Vector dir, int ticksLeft) {
            this.center = center.clone();
            this.dir = dir.clone();
            this.ticksLeft = ticksLeft;
        }
    }

    private final int maxShots;
    private final int armedWindowTicks;
    private final double forceMultiplier;
    private final int extraBolts;
    private final double extraBoltSpread;
    private final int lingerTicks;
    private final int lingerVisualInterval;
    private final Aoe aoe;
    private final SoundEffect activationSound;
    private final SoundEffect thunderSound;
    private final VisualEffect lingerVisual;

    private int shotsRemaining = 0;
    private int armedTicksLeft = 0;
    private final List<LingerZone> lingerZones = new ArrayList<>();

    public ThunderArrow(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        if (!deferCooldown) {
            throw new IllegalStateException("ThunderArrow requires cooldown_starts: RESOLVE");
        }
        this.maxShots = Configs.requireInt(this.config, "shots");
        this.armedWindowTicks = (int) Math.round(Configs.requireDouble(this.config, "armed_window") * Heroes.TICKS_PER_SECOND);
        this.forceMultiplier = Configs.requireDouble(this.config, "force_multiplier");
        this.extraBolts = Configs.requireInt(this.config, "extra_bolts");
        this.extraBoltSpread = Configs.requireDouble(this.config, "extra_bolt_spread");
        this.lingerTicks = Configs.requireInt(this.config, "linger_ticks");
        this.lingerVisualInterval = Math.max(1, Configs.requireInt(this.config, "linger_visual_interval"));
        this.aoe = new Aoe(Configs.requireSection(this.config, "aoe"), this);
        this.activationSound = new SoundEffect(Configs.requireSection(this.config, "visuals.activation_sound"));
        this.thunderSound = SoundEffect.optional(this.config, "visuals.thunder_sound");
        this.lingerVisual = VisualEffect.optional(this.config, "visuals.linger_visual");
    }

    @Override
    public boolean isArmed() {
        return shotsRemaining > 0;
    }

    @Override
    public boolean hasPriority() {
        return true;
    }

    @Override
    public void disarm() {
        shotsRemaining = 0;
        armedTicksLeft = 0;
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !isArmed() && super.canUse(hero);
    }

    @Override
    public boolean isIndependent() {
        return true;
    }

    @Override
    public void perform(Hero hero) {
        shotsRemaining = maxShots;
        armedTicksLeft = armedWindowTicks;
        Armable.disarmOthers(hero, this);
        activationSound.play(hero.getController().getLocation(), hero.getController());
        hero.getController().sendActionBar(GameConfigManager.getMessage("ability.greenhood.thunder-armed",
                Map.of("shots", String.valueOf(shotsRemaining))));
    }

    @Override
    public boolean fireFromBow(Hero hero, GreenHoodBow bow, AbstractArrow arrow, Vector aim,
                               double charge, int overchargeTicks, double force) {
        shotsRemaining--;
        if (shotsRemaining <= 0) {
            armedTicksLeft = 0;
            resolveCooldown(hero);
        }
        double speed = bow.launchSpeed(force, forceMultiplier);
        bow.launch(arrow, aim, speed, new ArrowShot() {
            @Override
            public void onEntityHit(Hero h, LivingEntity victim, AbstractArrow a) {
                strike(h, victim.getLocation(), a.getVelocity());
                a.remove();
            }

            @Override
            public void onGroundHit(Hero h, AbstractArrow a) {
                strike(h, a.getLocation(), a.getVelocity());
                a.remove();
            }
        });
        return true;
    }

    private void strike(Hero hero, Location loc, Vector dir) {
        if (!PracticeManager.isWithinPracticeBounds(hero, loc)) return;
        if (loc.getWorld() != null) {
            loc.getWorld().strikeLightningEffect(loc);
            for (int i = 0; i < extraBolts; i++) {
                double angle = (2.0 * Math.PI * i) / Math.max(1, extraBolts);
                Location offset = loc.clone().add(
                        Math.cos(angle) * extraBoltSpread, 0, Math.sin(angle) * extraBoltSpread);
                if (PracticeManager.isWithinPracticeBounds(hero, offset)) {
                    loc.getWorld().strikeLightningEffect(offset);
                }
            }
        }
        thunderSound.play(loc, hero.getController());

        LingerZone zone = new LingerZone(loc, dir, Math.max(0, lingerTicks));
        aoe.detonate(loc, dir, hero, zone.hitVictims,
                (victim, hitLoc) -> zone.hitVictims.add(victim.getUniqueId()),
                zone.worldTargetHistory, true);
        if (zone.ticksLeft > 0) {
            lingerZones.add(zone);
        }
    }

    @Override
    protected void onTick(Hero hero) {
        if (!lingerZones.isEmpty()) {
            for (LingerZone zone : new ArrayList<>(lingerZones)) {
                zone.ticksLeft--;
                if (zone.ticksLeft < 0 || !PracticeManager.isWithinPracticeBounds(hero, zone.center)) {
                    lingerZones.remove(zone);
                    continue;
                }
                // Re-check the AoE excluding already-struck victims so each enemy is hit at most once.
                aoe.detonate(zone.center, zone.dir, hero, zone.hitVictims,
                        (victim, hitLoc) -> zone.hitVictims.add(victim.getUniqueId()),
                        zone.worldTargetHistory, false);
                if (++zone.tickCounter % lingerVisualInterval == 0) {
                    lingerVisual.play(zone.center, new Vector(0, 1, 0), hero.getSkin().getId());
                }
            }
        }

        if (shotsRemaining <= 0) return;
        if (--armedTicksLeft <= 0) {
            disarm();
            resolveCooldown(hero);
        } else if (hero.getController() != null) {
            double secs = armedTicksLeft / (double) Heroes.TICKS_PER_SECOND;
            hero.getController().showActionBarPrompt(GameConfigManager.getMessage("ability.greenhood.thunder-timer",
                    Map.of("shots", String.valueOf(shotsRemaining), "seconds", String.format("%.1f", secs))));
        }
    }

    @Override
    public void onDeath(Hero hero) {
        disarm();
        StatusEffects.removeAllFrom(this);
        super.onDeath(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        disarm();
        lingerZones.clear();
        StatusEffects.removeAllFrom(this);
        super.onOwnerLost(hero);
    }
}
