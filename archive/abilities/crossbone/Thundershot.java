package me.stolyy.heroes.ability.kit.crossbone;

import me.stolyy.heroes.ability.Armable;
import me.stolyy.heroes.ability.template.Aoe;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

/**
 * Crossbone's ultimate ({@code type: thundershot}): arms the next 3 crossbow loads with priority,
 * grants hidden Quick Charge ({@code quick_charge_level}) while armed, costs 0 Quiver arrows, and summons an instant
 * silent lightning strike + {@link Aoe} slow blast at every bolt's contact point (passing through
 * ceilings). Cooldown starts on the final shot, expiry of {@code armed_window}, or death.
 */
public class Thundershot extends BaseAbility implements ArmedCrossbowShot {
    private final int maxShots;
    private final long armedWindowMs;
    private final int quickChargeLevel;
    private final double speed;
    private final Aoe aoe;
    private final SoundEffect activationSound;
    private final SoundEffect fireSound;

    private final ArmMode armMode;
    private CrossboneCrossbow crossbow;
    private int shotsRemaining = 0;
    private long armedExpiresAtMs = 0L;

    public Thundershot(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.maxShots = Configs.requireInt(this.config, "shots");
        this.armedWindowMs = Math.round(Configs.requireDouble(this.config, "armed_window") * 1000.0);
        this.quickChargeLevel = Configs.requireInt(this.config, "quick_charge_level");
        this.armMode = ArmMode.read(this.config);
        this.speed = Configs.requireDouble(this.config, "speed");
        this.aoe = new Aoe(Configs.requireSection(this.config, "aoe"), this);
        this.activationSound = SoundEffect.optional(this.config, "visuals.activation_sound");
        this.fireSound = SoundEffect.optional(this.config, "visuals.fire_sound");
    }

    @Override
    public void initialize(Hero hero) {
        this.crossbow = hero.findAbility(CrossboneCrossbow.class)
                .orElseThrow(() -> new IllegalStateException(
                        "Thundershot on hero '" + hero.getName() + "' requires a CrossboneCrossbow primary"));
    }

    @Override
    public boolean isArmed() {
        return shotsRemaining > 0;
    }

    @Override
    public void disarm() {
        shotsRemaining = 0;
        armedExpiresAtMs = 0L;
    }

    @Override
    public boolean hasPriority() {
        return true;
    }

    @Override
    public ShotKind shotKind() {
        return ShotKind.THUNDERSHOT;
    }

    @Override
    public ArmMode armMode() {
        return armMode;
    }

    @Override
    public int arrowsToCommit(int availableArrows) {
        // X19: Thundershot neither consumes nor refills Quiver.
        return 0;
    }

    @Override
    public int shotCountForLoad(int committedArrows) {
        return 1;
    }

    @Override
    public int quickChargeLevel(int crossbowLevel) {
        return quickChargeLevel;
    }

    @Override
    protected boolean canUse(Hero hero) {
        return shotsRemaining <= 0;
    }

    @Override
    public void perform(Hero hero) {
        Armable.disarmOthers(hero, this);
        shotsRemaining = maxShots;
        armedExpiresAtMs = System.currentTimeMillis() + armedWindowMs;
        activationSound.play(hero.getController());
        crossbow.onAbilityArmed(hero, this);
    }

    @Override
    public void fireLoaded(Hero hero, CrossboneCrossbow weapon, int shotCount, Vector aim) {
        if (shotsRemaining > 0) {
            shotsRemaining--;
        }

        fireSound.play(hero.getController().getLocation(), hero.getController());

        weapon.launchTrackedArrow(hero, aim, speed, new CrossboneCrossbow.ArrowHandler() {
            @Override
            public void onEntityHit(Hero h, LivingEntity victim, AbstractArrow arrow) {
                strikeAt(h, victim.getLocation());
                arrow.remove();
            }

            @Override
            public void onGroundHit(Hero h, AbstractArrow arrow, Block hitBlock) {
                strikeAt(h, arrow.getLocation());
                arrow.remove();
            }
        });

        if (shotsRemaining <= 0) {
            armedExpiresAtMs = 0L;
            resolveCooldown(hero);
            weapon.syncCrossbowItem(hero);
        }
    }

    private void strikeAt(Hero hero, Location strikeLoc) {
        // Silent visual bolt (Claude #7) paired with our own match-scoped center_sound in aoe.
        strikeLoc.getWorld().spigot().strikeLightningEffect(strikeLoc, true);
        aoe.detonate(strikeLoc, null, hero, null, damage, knockback);
    }

    @Override
    protected void onTick(Hero hero) {
        if (shotsRemaining > 0 && armedExpiresAtMs > 0L && System.currentTimeMillis() >= armedExpiresAtMs) {
            shotsRemaining = 0;
            armedExpiresAtMs = 0L;
            resolveCooldown(hero);
            crossbow.syncCrossbowItem(hero);
        }
    }

    @Override
    public String getActiveStatusText() {
        if (shotsRemaining <= 0) return null;
        String key = shotsRemaining == 1
                ? "ability.crossbone.thundershot-shot-left"
                : "ability.crossbone.thundershot-shots-left";
        return GameConfigManager.getMessageString(key).replace("{shots}", String.valueOf(shotsRemaining));
    }

    @Override
    public void onDeath(Hero hero) {
        if (shotsRemaining > 0) {
            shotsRemaining = 0;
            armedExpiresAtMs = 0L;
        }
        super.onDeath(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        shotsRemaining = 0;
        armedExpiresAtMs = 0L;
        StatusEffects.removeAllFrom(this);
        super.onOwnerLost(hero);
    }
}
