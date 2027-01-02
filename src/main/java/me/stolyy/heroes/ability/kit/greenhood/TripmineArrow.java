package me.stolyy.heroes.ability.kit.greenhood;

import me.stolyy.heroes.ability.Armable;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.ability.template.Planted;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.ItemDisplayBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class TripmineArrow extends BaseAbility implements ArmedShot {
    private final int timerTicks;
    private final double mineRadius;
    private final double mineDamage;
    private final double mineKnockback;
    private final int maxMines;
    private final float mineDisplayScale;
    private final Material mineDisplayMaterial;

    private final int triggerDelayTicks;
    private final double forceMultiplier;
    private final SoundEffect armSound;
    private final DrawSounds drawSounds;
    private final SoundEffect plantSound;
    private final SoundEffect stickSound;
    private final SoundEffect triggerSound;
    private final SoundEffect beepSound;
    private final int beepIntervalTicks;
    private final SoundEffect explosionSound;
    private final SoundEffect hitSound;
    private final VisualEffect markerVisual;
    private final VisualEffect explosionVisual;

    private boolean armed;
    private boolean recharging;
    private final List<Mine> mines = new ArrayList<>();

    public TripmineArrow(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.timerTicks = Configs.requireInt(this.config, "tripmine_timer_ticks");
        this.mineRadius = Configs.requireDouble(this.config, "tripmine_radius");
        this.mineDamage = Configs.requireDouble(this.config, "tripmine_damage");
        this.mineKnockback = Configs.requireDouble(this.config, "tripmine_knockback");
        this.maxMines = Configs.requireInt(this.config, "max_mines");
        this.mineDisplayScale = (float) Configs.requireDouble(this.config, "visuals.mine_display_scale");
        this.mineDisplayMaterial = Material.valueOf(Configs.requireString(this.config, "visuals.mine_display_material").toUpperCase());
        this.triggerDelayTicks = Configs.requireInt(this.config, "trigger_delay_ticks");
        this.forceMultiplier = Configs.requireDouble(this.config, "force_multiplier");
        this.armSound = new SoundEffect(Configs.requireSection(this.config, "visuals.arm_sound"));
        this.drawSounds = DrawSounds.fromConfig(Configs.requireSection(this.config, "visuals"));
        this.plantSound = new SoundEffect(Configs.requireSection(this.config, "visuals.plant_sound"));
        this.stickSound = new SoundEffect(Configs.requireSection(this.config, "visuals.stick_sound"));
        this.triggerSound = new SoundEffect(Configs.requireSection(this.config, "visuals.trigger_sound"));
        this.beepSound = new SoundEffect(Configs.requireSection(this.config, "visuals.beep_sound"));
        this.beepIntervalTicks = Configs.requireInt(this.config, "visuals.beep_interval_ticks");
        if (beepIntervalTicks < 1) {
            throw new IllegalStateException("TripmineArrow beep_interval_ticks must be at least 1, got " + beepIntervalTicks);
        }
        this.explosionSound = new SoundEffect(Configs.requireSection(this.config, "visuals.explosion_sound"));
        this.hitSound = new SoundEffect(Configs.requireSection(this.config, "visuals.hit_sound"));
        this.markerVisual = new VisualEffect(Configs.requireSection(this.config, "visuals.tripmine_display"));
        this.explosionVisual = new VisualEffect(Configs.requireSection(this.config, "visuals.explosion_visual"));
    }

    private void addMine(Hero owner, Location contact, @Nullable LivingEntity attached) {
        while (mines.size() >= maxMines && !mines.isEmpty()) {
            Mine oldest = mines.remove(0);
            oldest.planted.cleanup();
        }
        mines.add(new Mine(owner, contact, attached));
    }

    @Override
    public boolean isArmed() {
        return armed;
    }

    @Override
    public void disarm() {
        armed = false;
    }

    @Override
    public DrawSounds drawSounds(DrawSounds barrage) {
        return drawSounds;
    }

    @Override
    public void perform(Hero hero) {
        armed = true;
        Armable.disarmOthers(hero, this);
        armSound.play(hero.getController().getLocation(), hero.getController());
        hero.getController().sendMessage(GameConfigManager.getMessage("ability.greenhood.tripmine-armed"));
    }

    @Override
    public boolean fireFromBow(Hero hero, GreenHoodBow bow, AbstractArrow arrow, Vector aim,
                               double charge, int overchargeTicks, double force) {
        armed = false;
        double speed = bow.launchSpeed(force, forceMultiplier);
        bow.launch(arrow, aim, speed, new ArrowShot() {
            @Override
            public void onEntityHit(Hero h, LivingEntity victim, AbstractArrow a) {
                Location contact = a.getLocation();
                a.remove();
                if (!PracticeManager.isWithinPracticeBounds(h, contact)) return;
                addMine(h, contact, victim);
                stickSound.play(contact, h.getController());
                notifyTarget(h, "ability.greenhood.tripmine-stuck", victim);
            }

            @Override
            public void onGroundHit(Hero h, AbstractArrow a) {
                Location contact = a.getLocation();
                a.remove();
                if (!PracticeManager.isWithinPracticeBounds(h, contact)) return;
                addMine(h, contact, null);
                plantSound.play(contact, h.getController());
            }
        });
        return true;
    }

    @Override
    protected void onTick(Hero hero) {
        for (Mine mine : new ArrayList<>(mines)) {
            if (mine.tick()) mines.remove(mine);
        }
        // The cooldown runs from the arming press, so it can finish while the shot is still loaded;
        // that shot is the readiness then, and no line is sent.
        boolean wasRecharging = recharging;
        recharging = cooldown.getTimeRemaining() > 0;
        if (wasRecharging && !recharging && !armed && !hero.isEliminated()) {
            hero.getController().sendMessage(GameConfigManager.getMessage("ability.greenhood.tripmine-ready"));
        }
    }

    private static void notifyTarget(Hero owner, String messagePath, LivingEntity target) {
        owner.getController().sendMessage(GameConfigManager.getMessage(messagePath, Map.of("target", target.getName())));
    }

    @Override
    public boolean isIndependent() {
        return true;
    }

    @Override
    public void onOwnerLost(Hero hero) {
        for (Mine mine : mines) {
            mine.planted.cleanup();
        }
        mines.clear();
    }

    @Override
    public void onDeath(Hero hero) {
        disarm();
        super.onDeath(hero);
    }

    private class Mine {
        private final Hero owner;
        private final Planted planted;
        private int ticksLeft = timerTicks;
        private int fuseTicksLeft = -1;

        Mine(Hero owner, Location location, @Nullable LivingEntity attached) {
            this.owner = owner;
            ItemDisplay display = ItemDisplayBuilder.create(location)
                    .item(new ItemStack(mineDisplayMaterial))
                    .scale(mineDisplayScale)
                    .spawn();
            this.planted = new Planted(location, attached, display);
            if (attached != null) this.fuseTicksLeft = triggerDelayTicks;
        }

        void detonateNow(LivingEntity self) {
            Location loc = planted.location();
            planted.cleanup();
            detonate(self, loc);
        }

        boolean tick() {
            LivingEntity self = owner.getController() != null ? owner.getController().getEntity() : null;
            if (self == null) return true;

            planted.sync();
            if (!planted.isWithin(owner)) {
                planted.cleanup();
                return true;
            }
            Location loc = planted.location();

            if (fuseTicksLeft >= 0) {
                markerVisual.play(loc);
                if ((triggerDelayTicks - fuseTicksLeft) % beepIntervalTicks == 0) beepSound.play(loc, owner.getController());
                if (--fuseTicksLeft < 0) {
                    detonate(self, loc);
                    return true;
                }
                return false;
            }

            ticksLeft--;
            if (ticksLeft % 5 == 0) markerVisual.play(loc);

            Set<LivingEntity> inside = Hitbox.sphere(loc, mineRadius)
                    .exclude(self)
                    .excludeTeammates(self)
                    .harmless()
                    .get();
            boolean triggered = !inside.isEmpty();

            if (triggered) {
                triggerSound.play(loc, owner.getController());
                notifyTarget(owner, "ability.greenhood.tripmine-tripped", inside.iterator().next());
            }

            if (triggered || ticksLeft <= 0) {
                if (triggerDelayTicks > 0) {
                    fuseTicksLeft = triggerDelayTicks;
                    return false;
                }
                detonate(self, loc);
                return true;
            }
            return false;
        }

        private void detonate(LivingEntity self, Location loc) {
            planted.cleanup();
            explosionSound.play(loc, owner.getController());
            explosionVisual.play(loc);
            List<LivingEntity> struck = new ArrayList<>();
            Hitbox.sphere(loc, mineRadius)
                    .exclude(self)
                    .excludeTeammates(self)
                    .onHit(victim -> {
                        boolean accepted = TripmineArrow.this.hit(owner, victim)
                                .damage(mineDamage)
                                .knockback(mineKnockback)
                                .fromLocation(loc)
                                .execute();
                        if (accepted) struck.add(victim);
                    })
                    .check();
            // Once per explosion however many it hit: identical sounds on one tick only add up to a louder one.
            if (!struck.isEmpty()) hitSound.play(loc, owner.getController());
        }
    }
}
