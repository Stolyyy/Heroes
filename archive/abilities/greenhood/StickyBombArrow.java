package me.stolyy.heroes.ability.kit.greenhood;

import me.stolyy.heroes.ability.Armable;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.ability.template.Planted;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.DamageWatch;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Loads a bomb onto the next bow shot. It sticks to the first enemy or block it touches and explodes when its
 * fuse runs out, or the tick after its carrier takes damage from anyone when {@code explode_on_hit} is on.
 */
public class StickyBombArrow extends BaseAbility implements ArmedShot {
    private final int fuseTicks;
    private final boolean explodeOnHit;
    private final double forceMultiplier;
    private final float displayScale;
    private final Material displayMaterial;
    private final int markerIntervalTicks;
    private final SoundEffect armSound;
    private final SoundEffect stickSound;
    private final SoundEffect beepSound;
    private final SoundEffect explosionSound;
    private final SoundEffect hitSound;
    private final VisualEffect markerVisual;
    private final VisualEffect explosionVisual;

    private boolean armed;
    private final List<Bomb> bombs = new ArrayList<>();

    public StickyBombArrow(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        if (ammo == null) {
            throw new IllegalStateException("StickyBombArrow requires an ammo block");
        }
        this.fuseTicks = Configs.requireInt(this.config, "fuse_ticks");
        this.explodeOnHit = Configs.requireBoolean(this.config, "explode_on_hit");
        this.forceMultiplier = Configs.requireDouble(this.config, "force_multiplier");
        this.displayScale = (float) Configs.requireDouble(this.config, "visuals.mine_display_scale");
        this.displayMaterial = Material.valueOf(Configs.requireString(this.config, "visuals.mine_display_material").toUpperCase());
        this.markerIntervalTicks = Configs.requireInt(this.config, "visuals.marker_interval_ticks");
        this.armSound = new SoundEffect(Configs.requireSection(this.config, "visuals.arm_sound"));
        this.stickSound = new SoundEffect(Configs.requireSection(this.config, "visuals.trigger_sound"));
        this.beepSound = new SoundEffect(Configs.requireSection(this.config, "visuals.beep_sound"));
        this.explosionSound = new SoundEffect(Configs.requireSection(this.config, "visuals.explosion_sound"));
        this.hitSound = new SoundEffect(Configs.requireSection(this.config, "visuals.hit_sound"));
        this.markerVisual = new VisualEffect(Configs.requireSection(this.config, "visuals.tripmine_display"));
        this.explosionVisual = new VisualEffect(Configs.requireSection(this.config, "visuals.explosion_visual"));
    }

    @Override
    public boolean isArmed() {
        return armed;
    }

    /** The bomb was paid for when it was loaded, so unloading it unfired gives it back. */
    @Override
    public void disarm() {
        if (!armed) return;
        armed = false;
        ammo.addAmmo(1);
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !armed && super.canUse(hero);
    }

    @Override
    public void perform(Hero hero) {
        armed = true;
        Armable.disarmOthers(hero, this);
        armSound.play(hero.getController().getLocation(), hero.getController());
        sendBombCount(hero, "ability.greenhood.sticky-bomb-loaded");
    }

    @Override
    public boolean fireFromBow(Hero hero, GreenHoodBow bow, AbstractArrow arrow, Vector aim,
                               double charge, int overchargeTicks, double force) {
        armed = false;
        bow.launch(arrow, aim, bow.launchSpeed(force, forceMultiplier), new ArrowShot() {
            @Override
            public void onEntityHit(Hero h, LivingEntity victim, AbstractArrow a) {
                Location contact = contactPoint(a, victim);
                a.remove();
                if (stick(h, contact, victim)) {
                    h.getController().sendMessage(GameConfigManager.getMessage(
                            "ability.greenhood.sticky-bomb-stuck", Map.of("target", victim.getName())));
                }
            }

            @Override
            public void onGroundHit(Hero h, AbstractArrow a) {
                Location contact = a.getLocation();
                a.remove();
                stick(h, contact, null);
            }
        });
        return true;
    }

    private boolean stick(Hero owner, Location contact, @Nullable LivingEntity carrier) {
        if (!PracticeManager.isWithinPracticeBounds(owner, contact)) return false;
        bombs.add(new Bomb(owner, contact, carrier));
        stickSound.play(contact, owner.getController());
        return true;
    }

    /**
     * The spot on the victim's body nearest to where the arrow came from. The arrow itself can already be blocks
     * past them when the hit is found, and a bomb behind them would knock them towards the shooter.
     */
    private static Location contactPoint(AbstractArrow arrow, LivingEntity victim) {
        Vector from = arrow.getLocation().toVector().subtract(arrow.getVelocity());
        BoundingBox body = victim.getBoundingBox();
        return new Location(victim.getWorld(),
                Math.clamp(from.getX(), body.getMinX(), body.getMaxX()),
                Math.clamp(from.getY(), body.getMinY(), body.getMaxY()),
                Math.clamp(from.getZ(), body.getMinZ(), body.getMaxZ()));
    }

    @Override
    protected void onTick(Hero hero) {
        rechargeBombs(hero);
        for (Bomb bomb : new ArrayList<>(bombs)) {
            // An earlier explosion in this loop can end the match, which clears every bomb.
            if (bombs.contains(bomb)) bomb.tick();
        }
    }

    /** The hotbar only ticks the ammo of the primary, secondary and smash, so a passive recharges its own. */
    private void rechargeBombs(Hero hero) {
        if (hero.isEliminated()) return;
        int before = ammo.getCurrent();
        ammo.tick();
        if (ammo.getCurrent() > before) sendBombCount(hero, "ability.greenhood.sticky-bomb-ready");
    }

    private void sendBombCount(Hero hero, String messagePath) {
        hero.getController().sendMessage(GameConfigManager.getMessage(messagePath,
                Map.of("bombs", String.valueOf(ammo.getCurrent()), "max", String.valueOf(ammo.getMax()))));
    }

    @Override
    public boolean isIndependent() {
        return true;
    }

    @Override
    public void onDeath(Hero hero) {
        disarm();
        super.onDeath(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        for (Bomb bomb : new ArrayList<>(bombs)) {
            bomb.remove();
        }
        super.onOwnerLost(hero);
    }

    private class Bomb {
        private final Hero owner;
        private final @Nullable LivingEntity carrier;
        private final Planted planted;
        private final @Nullable DamageWatch carrierHits;
        private int fuseLeft = fuseTicks;
        private int ticksToMarker;
        private @Nullable Integer carrierHitTick;

        Bomb(Hero owner, Location contact, @Nullable LivingEntity carrier) {
            this.owner = owner;
            this.carrier = carrier;
            ItemDisplay display = ItemDisplayBuilder.create(contact)
                    .item(new ItemStack(displayMaterial))
                    .scale(displayScale)
                    .spawn();
            this.planted = new Planted(contact, carrier, display);
            this.carrierHits = explodeOnHit && carrier != null
                    ? DamageWatch.start(carrier, this::onCarrierDamaged) : null;
        }

        private void onCarrierDamaged() {
            if (carrierHitTick == null) carrierHitTick = Bukkit.getCurrentTick();
        }

        void tick() {
            planted.sync();
            if (carrierGone() || !planted.isWithin(owner) || owner.getController().getEntity() == null) {
                remove();
                return;
            }
            if (carrierHitTick != null) {
                // The hit's own knockback has to land first, so the explosion waits for the next tick.
                if (Bukkit.getCurrentTick() > carrierHitTick) detonate();
                return;
            }
            if (--fuseLeft <= 0) {
                detonate();
            } else {
                blink();
            }
        }

        /** Dead, waiting to respawn, eliminated, or out of the match. */
        private boolean carrierGone() {
            return carrier != null && (!carrier.isValid() || !Hitbox.isAlive(carrier));
        }

        /** A flash and a beep. The gap between them shrinks in step with the fuse. */
        private void blink() {
            if (ticksToMarker-- > 0) return;
            markerVisual.play(planted.location());
            beepSound.play(planted.location(), owner.getController());
            ticksToMarker = markerIntervalTicks * fuseLeft / fuseTicks;
        }

        void remove() {
            bombs.remove(this);
            if (carrierHits != null) carrierHits.stop();
            planted.cleanup();
        }

        private void detonate() {
            // Gone before it deals damage, so its own explosion can't set it off again.
            remove();
            Location center = planted.location();
            LivingEntity self = owner.getController().getEntity();
            explosionSound.play(center, owner.getController());
            explosionVisual.play(center);
            boolean[] struck = {false};
            Hitbox.sphere(center, radius)
                    .exclude(self)
                    .excludeTeammates(self)
                    .filter(victim -> PracticeManager.isWithinPracticeBounds(owner, victim.getLocation()))
                    .onHit(victim -> struck[0] |= hit(owner, victim)
                            .damage(damage)
                            .knockback(knockback)
                            .fromLocation(center)
                            .execute())
                    .check();
            // Once per explosion however many it hit: identical sounds on one tick only add up to a louder one.
            if (struck[0]) hitSound.play(center, owner.getController());
        }
    }
}
