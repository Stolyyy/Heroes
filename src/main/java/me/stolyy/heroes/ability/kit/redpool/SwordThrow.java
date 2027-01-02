package me.stolyy.heroes.ability.kit.redpool;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.ability.template.Projectile;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.physics.BodyPath;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.AbstractDisplayBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

/**
 * Sword Throw ({@code type: swordthrow}, on Q or as the secondary): throws the katana in Redpool's off
 * hand, which this ability keeps there on kits whose primary doesn't. It sticks in the enemy or block it hits, or
 * hangs in the air at the end of its range, for {@code recall_window} seconds.
 * Hitting an enemy readies his dash ({@code hit_readies_dash}), so he can follow it up.
 * Pressing its key again in that time, or his primary with {@code recall_key: PRIMARY}, flies him to it, up to
 * {@code max_flight} blocks.
 * With {@code sneak_cancels} sneaking calls it back to his hand instead, also while it is still flying. If it is in an enemy, he rips it out
 * and the {@code strike:} sends them the way he is looking.
 */
public class SwordThrow extends Projectile {
    private static final int OFFHAND_SYNC_TICKS = 10;
    private static final double MIN_FLIGHT = 0.5;
    /** One click keeps sending use packets for a few ticks; without this, those would dash him after a short flight. */
    private static final int POST_RECALL_LOCKOUT_TICKS = 6;

    /** What he presses to fly to the sword. PRIMARY replaces his dash for as long as the sword is out there. */
    private enum RecallKey { SAME, PRIMARY }

    private final RecallKey recallKey;
    private final boolean sneakCancels;
    private final int windowTicks;
    private final double flySpeed;
    private final int easeInTicks;
    private final int easeOutTicks;
    private final double arrivalCarry;
    private final double maxFlight;
    private final double stopBefore;
    private final double arrivalHop;
    private final double strikeReach;
    private final double strikeDamage;
    private final double strikeKnockback;
    private final double strikeVerticalKnockback;
    private final boolean hitReadiesDash;
    private final int singleDashTicks;
    private final SoundEffect readySound;
    private final SoundEffect flySound;
    private final SoundEffect strikeSound;
    private final SoundEffect returnSound;

    private boolean swordOut;
    private int windowLeft;
    private @Nullable Location stuckAt;
    private @Nullable LivingEntity stuckIn;
    private Vector stuckDirection = new Vector(0, 0, 1);
    private @Nullable ItemDisplay stuckDisplay;
    private @Nullable Flight flight;
    private Vector lastStep = new Vector();
    private double victimY;
    private boolean primaryArmed;
    private boolean wasSneaking;
    private int offhandSyncTick;

    /** The way to the sword, with how far along it he is after each tick: it speeds up, then slows down again. */
    private static final class Flight {
        final BodyPath path;
        final double[] distanceAfter;
        int elapsed;

        Flight(BodyPath path, double speed, int easeInTicks, int easeOutTicks) {
            this.path = path;
            this.distanceAfter = path.length() < MIN_FLIGHT ? new double[0]
                    : schedule(path.length(), speed, easeInTicks, easeOutTicks);
        }

        private static double[] schedule(double length, double speed, int easeInTicks, int easeOutTicks) {
            for (int ticks = 1; ; ticks++) {
                double[] after = new double[ticks];
                double total = 0;
                for (int tick = 0; tick < ticks; tick++) {
                    double in = (tick + 1.0) / (easeInTicks + 1);
                    double out = (double) (ticks - tick) / (easeOutTicks + 1);
                    total += speed * Math.min(1, Math.min(in, out));
                    after[tick] = total;
                }
                if (total < length) continue;
                for (int tick = 0; tick < ticks; tick++) after[tick] *= length / total;
                return after;
            }
        }

        boolean arrived() {
            return elapsed >= distanceAfter.length;
        }

        Vector nextStep() {
            double from = elapsed == 0 ? 0 : distanceAfter[elapsed - 1];
            return path.at(distanceAfter[elapsed++]).subtract(path.at(from));
        }
    }


    public SwordThrow(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.recallKey = RecallKey.valueOf(Configs.requireString(this.config, "recall_key").toUpperCase());
        this.sneakCancels = Configs.requireBoolean(this.config, "sneak_cancels");
        this.windowTicks = (int) Math.round(Configs.requireDouble(this.config, "recall_window") * Heroes.TICKS_PER_SECOND);
        this.flySpeed = Configs.requireDouble(this.config, "fly_speed");
        if (flySpeed <= 0) throw new IllegalStateException("Sword Throw fly_speed must be > 0, got " + flySpeed);
        this.easeInTicks = (int) Math.round(Configs.requireDouble(this.config, "ease_in") * Heroes.TICKS_PER_SECOND);
        this.easeOutTicks = (int) Math.round(Configs.requireDouble(this.config, "ease_out") * Heroes.TICKS_PER_SECOND);
        this.arrivalCarry = Configs.requireDouble(this.config, "arrival_carry");
        this.maxFlight = Configs.requireDouble(this.config, "max_flight");
        this.stopBefore = Configs.requireDouble(this.config, "stop_before");
        this.arrivalHop = Configs.requireDouble(this.config, "arrival_hop");
        ConfigurationSection strike = Configs.requireSection(this.config, "strike");
        this.strikeReach = Configs.requireDouble(strike, "reach");
        this.strikeDamage = Configs.requireDouble(strike, "damage");
        this.strikeKnockback = Configs.requireDouble(strike, "knockback");
        this.strikeVerticalKnockback = Configs.requireDouble(strike, "vertical_knockback");
        this.hitReadiesDash = Configs.requireBoolean(this.config, "hit_readies_dash");
        this.singleDashTicks = (int) Math.round(Configs.requireDouble(this.config, "single_dash_after_flight") * Heroes.TICKS_PER_SECOND);
        this.readySound = SoundEffect.optional(this.config, "visuals.ready_sound");
        this.flySound = SoundEffect.optional(this.config, "visuals.fly_sound");
        this.strikeSound = SoundEffect.optional(this.config, "visuals.strike_sound");
        this.returnSound = SoundEffect.optional(this.config, "visuals.return_sound");
    }

    static boolean isFlying(Hero hero) {
        return hero.findAbility(SwordThrow.class).map(sword -> sword.flight != null).orElse(false);
    }

    @Override
    protected boolean canUse(Hero hero) {
        return !swordOut && NotDeadYet.arms(hero) >= 2 && super.canUse(hero);
    }

    @Override
    protected boolean canRecast(Hero hero) {
        return recallKey == RecallKey.SAME && canFly(hero);
    }

    private boolean canFly(Hero hero) {
        return stuckAt != null && flight == null && !KatanaDash.isBusy(hero) && !NotDeadYet.isHeadless(hero)
                && !hero.status().blocks(StatusEffects.Restriction.MOVE)
                && !hero.status().blocks(StatusEffects.Restriction.ABILITIES);
    }

    /** Flies to the sword. The path is fixed here: he is there within a few ticks. */
    @Override
    protected boolean tryRecast(Hero hero) {
        fly(hero);
        return true;
    }

    private void fly(Hero hero) {
        Controller controller = hero.getController();
        Vector from = controller.getLocation().add(0, BodyPath.HEIGHT / 2, 0).toVector();
        Vector target = swordLocation().toVector();
        if (stuckIn != null) {
            Vector gap = target.clone().subtract(from);
            double distance = gap.length();
            target = distance <= stopBefore ? from.clone() : from.clone().add(gap.multiply((distance - stopBefore) / distance));
        }
        lastStep = new Vector();
        if (stuckIn != null) victimY = stuckIn.getLocation().getY();
        flight = new Flight(BodyPath.toward(stuckAt.getWorld(), from, target, maxFlight), flySpeed,
                easeInTicks, easeOutTicks);
        flySound.play(controller.getLocation(), controller);
    }

    @Override
    public void perform(Hero hero) {
        swordOut = true;
        syncOffhand(hero);
        hero.getController().getEntity().swingOffHand();
        super.perform(hero);
    }

    @Override
    protected void applyInteraction(Hero attacker, LivingEntity victim, Location hitLoc) {
        boolean landed = hit(attacker, victim)
                .damage(calcDamage(attacker, victim))
                .knockback(calcKnockback(attacker, victim))
                .direction(flightDirection())
                .execute();
        // A killing hit can end the game, which has already taken the sword back.
        if (!swordOut) return;
        stick(attacker, hitLoc, landed ? victim : null);
        if (landed && hitReadiesDash) {
            attacker.findAbility(KatanaDash.class).ifPresent(KatanaDash::readyAgain);
            readySound.play(attacker.getController().getLocation(), attacker.getController());
        }
    }

    @Override
    public void onHitWall(Hero hero, Location location) {
        super.onHitWall(hero, location);
        if (swordOut && stuckAt == null && PracticeManager.isWithinPracticeBounds(hero, location)) stick(hero, location, null);
    }

    @Override
    public void onExpire(Hero hero, Location location) {
        super.onExpire(hero, location);
        // Hitting nothing it hangs in the air where its range ended, so he can always fly to it.
        if (stuckAt == null) stick(hero, location, null);
    }

    private Vector flightDirection() {
        return currentDirection.clone().normalize();
    }

    private void stick(Hero hero, Location at, @Nullable LivingEntity victim) {
        stuckAt = at.clone();
        stuckIn = victim;
        stuckDirection = flightDirection();
        windowLeft = windowTicks;
        stuckDisplay = projVisual.spawnDisplay(stuckAt, hero.getSkin().getId());
        if (stuckDisplay != null) AbstractDisplayBuilder.orient(stuckDisplay, stuckDirection, projVisual.modelBackOffset());
    }

    private String recallKeyName() {
        if (recallKey == RecallKey.PRIMARY) return "Right-click";
        return getType() == AbilityType.SECONDARY ? "2" : "Q";
    }

    private Location swordLocation() {
        return stuckIn != null ? stuckIn.getLocation().add(0, stuckIn.getHeight() / 2, 0) : stuckAt;
    }

    @Override
    protected void onProjectileTick(Hero hero) {
        if (hero.isRespawning() || hero.isEliminated()) {
            takeBack(hero);
            return;
        }
        if (++offhandSyncTick >= OFFHAND_SYNC_TICKS) {
            offhandSyncTick = 0;
            syncOffhand(hero);
        }
        boolean sneaking = hero.getController().isSneaking();
        boolean sneakPressed = sneaking && !wasSneaking;
        wasSneaking = sneaking;
        // Next to a wall in the air that sneak grabs the wall.
        if (sneakCancels && sneakPressed && swordOut && flight == null && !DeadpoolParkour.isAtWall(hero)) {
            for (ProjectileInstance thrown : activeProjectiles) thrown.cleanup();
            activeProjectiles.clear();
            takeBack(hero);
            return;
        }
        // Over the edge of the practice arena the sword vanishes without expiring.
        if (swordOut && stuckAt == null && activeProjectiles.isEmpty()) takeBack(hero);
        if (stuckAt == null) return;
        if (stuckIn != null && (!stuckIn.isValid() || !Hitbox.isAlive(stuckIn)
                || !stuckIn.getWorld().equals(hero.getController().getLocation().getWorld()))) {
            takeBack(hero);
            return;
        }
        if (stuckIn != null && stuckDisplay != null) {
            AbstractDisplayBuilder.follow(stuckDisplay, swordLocation(), stuckDirection, projVisual.modelBackOffset());
        }
        if (flight != null) {
            tickFlight(hero, flight);
            return;
        }
        if (--windowLeft <= 0) {
            takeBack(hero);
            return;
        }
        if (recallKey == RecallKey.PRIMARY) armPrimary(hero);
        if (windowLeft % 4 == 0) {
            hero.getController().showActionBarPrompt(GameConfigManager.getMessage(
                    stuckIn != null && hitReadiesDash ? "ability.redpool.sword-hit" : "ability.redpool.sword-recall",
                    Map.of("key", recallKeyName(), "seconds", String.format("%.1f", windowLeft / (double) Heroes.TICKS_PER_SECOND),
                    "cancel", sneakCancels ? GameConfigManager.getMessageString("ability.redpool.sword-cancel") : "")));
        }
    }

    /** Hands his primary button to the flight. A button still held down has to be let go of first, or it would fly him at once. */
    private void armPrimary(Hero hero) {
        if (!canFly(hero)) {
            disarmPrimary(hero);
        } else if (!primaryArmed) {
            if (hero.getController().isUseHeld()) {
                hero.suppressPrimary(2);
                return;
            }
            primaryArmed = true;
            hero.setPrimaryOverride(() -> {
                primaryArmed = false;
                if (!canFly(hero)) return;
                fly(hero);
                hero.suppressPrimary(POST_RECALL_LOCKOUT_TICKS);
            });
        }
    }

    private void disarmPrimary(Hero hero) {
        if (!primaryArmed) return;
        primaryArmed = false;
        hero.clearPrimaryOverride();
    }

    /**
     * How far the enemy he flies to fell since the last tick (0 or less). He sinks along with them, or anyone knocked off
     * the map would drop out of reach before he gets there. Moving sideways or up still gets them away.
     */
    private double victimFall() {
        if (stuckIn == null) return 0;
        double y = stuckIn.getLocation().getY();
        double fall = Math.min(0, y - victimY);
        victimY = y;
        return fall;
    }

    private void tickFlight(Hero hero, Flight active) {
        Controller controller = hero.getController();
        if (hero.status().blocks(StatusEffects.Restriction.MOVE)) {
            takeBack(hero);
            return;
        }
        if (!active.arrived()) {
            lastStep = active.nextStep();
            controller.setVelocity(lastStep.clone().add(new Vector(0, victimFall(), 0)));
            return;
        }
        if (singleDashTicks > 0) hero.findAbility(KatanaDash.class).ifPresent(dash -> dash.singleNext(singleDashTicks));
        LivingEntity victim = stuckIn;
        // He keeps drifting the way he came instead of stopping dead.
        Vector carry = lastStep.lengthSquared() == 0 ? new Vector() : lastStep.clone().normalize().multiply(arrivalCarry);
        controller.setVelocity(carry.setY(Math.max(carry.getY(), arrivalHop)));
        takeBack(hero);
        if (victim != null) strike(hero, controller, victim);
    }

    private void strike(Hero hero, Controller controller, LivingEntity victim) {
        LivingEntity self = controller.getEntity();
        if (victim.getBoundingBox().getCenter().distance(controller.getCenter().toVector()) > strikeReach
                || !GameManager.canTarget(self, victim)) return;
        self.swingOffHand();
        strikeSound.play(victim.getEyeLocation(), controller);
        hit(hero, victim)
                .damage(strikeDamage)
                .knockback(strikeKnockback)
                .verticalKnockback(strikeVerticalKnockback)
                .direction(controller.getLocation().getDirection().normalize())
                .execute();
    }

    private void takeBack(Hero hero) {
        if (!swordOut) return;
        disarmPrimary(hero);
        clearSword();
        returnSound.play(hero.getController().getLocation(), hero.getController());
        syncOffhand(hero);
    }

    private void clearSword() {
        swordOut = false;
        flight = null;
        stuckAt = null;
        stuckIn = null;
        if (stuckDisplay != null) stuckDisplay.remove();
        stuckDisplay = null;
    }

    /** Shows the katana in his off hand, or empties the hand while the katana or the arm is gone. */
    private void syncOffhand(Hero hero) {
        EntityEquipment equipment = equipment(hero);
        if (equipment == null || hero.isRespawning()) return;
        boolean held = equipment.getItemInOffHand().getType() == Material.STICK;
        boolean wanted = !swordOut && NotDeadYet.arms(hero) >= 2;
        if (held == wanted) return;
        equipment.setItemInOffHand(wanted ? RedpoolVfx.katanaItem(hero) : null);
        // Pressing Q has just sent him his whole inventory with the katana still in it; this makes sure the last word is this one.
        if (hero.getController().getEntity() instanceof Player player) player.updateInventory();
    }

    private static void clearOffhand(Hero hero) {
        EntityEquipment equipment = equipment(hero);
        if (equipment != null && equipment.getItemInOffHand().getType() == Material.STICK) equipment.setItemInOffHand(null);
    }

    private static @Nullable EntityEquipment equipment(Hero hero) {
        Controller controller = hero.getController();
        return controller != null && controller.getEntity() != null ? controller.getEntity().getEquipment() : null;
    }

    private void drop(Hero hero) {
        for (ProjectileInstance thrown : activeProjectiles) thrown.cleanup();
        activeProjectiles.clear();
        disarmPrimary(hero);
        clearSword();
        clearOffhand(hero);
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        drop(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        drop(hero);
        super.onOwnerLost(hero);
    }
}
