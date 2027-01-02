package me.stolyy.heroes.ability.kit.redpool;

import me.stolyy.heroes.ability.template.CrouchDash;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Double Dash (PRIMARY, {@code type: katanadash}). Right-click dashes along aim, cutting enemies along the path;
 * a second dash is available within {@code recast_window} before cooldown begins. Hitting the same
 * target with both dashes triggers a Double Slash for bonus damage and knockback. With a {@code windup} he
 * crouches before each dash (Quick Draw); without one they come out at once. {@code dashes: 1} leaves out the second.
 */
public class KatanaDash extends CrouchDash {
    private final int dashes;
    private final int windowTicks;
    private final int recastGapTicks;
    private final boolean airStall;
    private final double doubleBonus;
    private final double doubleKbBonus;
    private final SoundEffect doubleSound;
    private final Set<UUID> firstHits = new HashSet<>();

    private int dashesUsed;
    private int windowEndsAt;
    private int recastFrom;
    private boolean doubleNow;
    private boolean stalling;
    private int singleUntil;
    private boolean single;

    public KatanaDash(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        if (!deferCooldown) throw new IllegalStateException("Double Dash needs cooldown_starts: RESOLVE");
        this.dashes = Configs.requireInt(this.config, "dashes");
        if (dashes != 1 && dashes != 2) throw new IllegalStateException("Double Dash dashes must be 1 or 2, got " + dashes);
        this.windowTicks = (int) Math.round(Configs.requireDouble(this.config, "recast_window") * 20);
        this.recastGapTicks = (int) Math.round(Configs.requireDouble(this.config, "recast_delay") * 20);
        this.airStall = Configs.requireBoolean(this.config, "windup_air_stall");
        this.doubleBonus = Configs.requireDouble(this.config, "double_slash_bonus");
        this.doubleKbBonus = Configs.requireDouble(this.config, "double_slash_knockback_bonus");
        this.doubleSound = SoundEffect.optional(this.config, "visuals.double_slash_sound");
    }

    /** Ends its cooldown, if it is running. */
    void readyAgain() {
        if (dashesUsed == 0) cooldown.forceReady();
    }

    /** The next dash he starts within {@code ticks} is a single one, without the second press. */
    void singleNext(int ticks) {
        singleUntil = Bukkit.getCurrentTick() + ticks;
    }

    /** Crouching for a dash or dashing. */
    static boolean isBusy(Hero hero) {
        return hero.findAbility(KatanaDash.class).map(dash -> dash.isWindingUp() || dash.currentDash != null).orElse(false);
    }

    @Override
    protected boolean canUse(Hero hero) {
        return dashesUsed == 0 && !NotDeadYet.isHeadless(hero) && !FinalDraw.isDrawing(hero)
                && !SwordThrow.isFlying(hero) && super.canUse(hero);
    }

    @Override
    protected boolean canRecast(Hero hero) {
        if (NotDeadYet.isHeadless(hero) || SwordThrow.isFlying(hero)) return false;
        int now = Bukkit.getCurrentTick();
        return dashesUsed == 1 && currentDash == null && !isWindingUp()
                && now >= recastFrom && now <= windowEndsAt;
    }

    @Override
    protected boolean tryRecast(Hero hero) {
        onCast(hero);
        if (windupMs(hero) > 0) windUpAgain(hero);
        else perform(hero);
        return true;
    }

    @Override
    protected void onWindupStart(Hero hero) {
        super.onWindupStart(hero);
        Controller controller = hero.getController();
        if (!airStall || WallDetection.isGrounded(controller.getEntity())) return;
        stalling = true;
        hero.getAttributes().addGravityMultiplier(controller, this, 0.0);
        controller.setVelocity(new Vector(0, 0, 0));
        controller.setFallDistance(0f);
    }

    private void endStall(Hero hero) {
        if (!stalling) return;
        stalling = false;
        hero.getAttributes().removeGravityModifier(hero.getController(), this);
    }

    /** Knocked out of the stall, he flies like anyone else; the dash still comes. */
    @Override
    public void onKnockbackTaken(Hero hero, Entity source, Vector knockback) {
        super.onKnockbackTaken(hero, source, knockback);
        endStall(hero);
    }

    @Override
    public void perform(Hero hero) {
        endStall(hero);
        if (dashesUsed == 0) {
            firstHits.clear();
            single = Bukkit.getCurrentTick() < singleUntil;
            singleUntil = 0;
        }
        dashesUsed++;
        super.perform(hero);
        if (currentDash == null) finish(hero); // stunned out of it
    }

    @Override
    protected void swing(LivingEntity self) {
        if (dashesUsed == 1) self.swingMainHand();
        else self.swingOffHand();
    }

    @Override
    protected void onDashEnd(Hero hero) {
        int now = Bukkit.getCurrentTick();
        if (dashesUsed < (single ? 1 : dashes)) {
            recastFrom = now + recastGapTicks;
            windowEndsAt = now + windowTicks;
        } else {
            finish(hero);
        }
    }

    @Override
    protected void onDashTick(Hero hero) {
        boolean waiting = dashesUsed == 1 && currentDash == null && !isWindingUp();
        if (waiting && Bukkit.getCurrentTick() > windowEndsAt) {
            finish(hero);
            return;
        }
        Controller c = hero.getController();
        if (waiting && Bukkit.getCurrentTick() % 4 == 0) {
            double left = Math.max(0, windowEndsAt - Bukkit.getCurrentTick()) / 20.0;
            c.showActionBarPrompt(GameConfigManager.getMessage("ability.redpool.dash-again",
                    Map.of("seconds", String.format("%.1f", left))));
        }
    }

    private void finish(Hero hero) {
        dashesUsed = 0;
        firstHits.clear();
        resolveCooldown(hero);
    }

    @Override
    protected void onHit(Hero hero, LivingEntity victim, Vector dashDir) {
        if (!PracticeManager.isWithinPracticeBounds(hero, victim.getLocation())) return;
        doubleNow = dashesUsed == 2 && firstHits.remove(victim.getUniqueId());
        if (dashesUsed == 1) firstHits.add(victim.getUniqueId());
        Location chest = victim.getLocation().add(0, victim.getHeight() * 0.6, 0);
        chest.getWorld().spawnParticle(Particle.SWEEP_ATTACK, chest, 1, 0, 0, 0, 0);
        chest.getWorld().spawnParticle(Particle.DUST, chest, 10, 0.2, 0.3, 0.2, 0, RedpoolVfx.BLOOD);
        if (doubleNow) {
            doubleSound.play(chest, hero.getController());
            chest.getWorld().spawnParticle(Particle.DUST, chest, 14, 0.3, 0.3, 0.3, 0, RedpoolVfx.GOLD);
            chest.getWorld().spawnParticle(Particle.CRIT, chest, 14, 0.25, 0.3, 0.25, 0.35);
        } else {
            hitSound.play(victim.getEyeLocation(), hero.getController());
        }
        applyInteraction(hero, victim, dashDir);
        doubleNow = false;
    }

    @Override
    protected double calcDamage(Hero hero, LivingEntity victim) {
        return super.calcDamage(hero, victim) + (doubleNow ? doubleBonus : 0);
    }

    @Override
    protected double calcKnockback(Hero hero, LivingEntity victim) {
        return super.calcKnockback(hero, victim) + (doubleNow ? doubleKbBonus : 0);
    }

    @Override
    public void onFormDeselected(Hero hero) {
        endStall(hero);
        if (currentDash != null) {
            currentDash.cleanup();
            currentDash = null;
        }
        if (dashesUsed > 0) {
            finish(hero);
        } else {
            firstHits.clear();
        }
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        endStall(hero);
        dashesUsed = 0;
        singleUntil = 0;
        firstHits.clear();
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        endStall(hero);
        dashesUsed = 0;
        firstHits.clear();
    }
}
