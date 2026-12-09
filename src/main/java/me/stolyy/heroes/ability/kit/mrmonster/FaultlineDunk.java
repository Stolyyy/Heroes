package me.stolyy.heroes.ability.kit.mrmonster;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.physics.WallDetection;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

/**
 * Airborne form of Mr. Monster's Faultline ({@code type: faultlinedunk}): a Donkey Kong
 * Forward-Air-style meteor dunk. Uses {@link BaseAbility}'s windup (form choice locked at press),
 * applies a brief aerial stall without restoring double jump, drives Mr. Monster down at the dunk when
 * there is a floor below him ({@code plunge_velocity}; over the void the stall stays, so the move never
 * throws him to his death), and launches airborne victims steeply
 * downward ({@code kb_angle}) while launching grounded victims outward ({@code ground_kb_angle})
 * so standing targets are not driven straight into the floor.
 */
public class FaultlineDunk extends BaseAbility {
    private final double forwardOffset;
    private final double verticalOffset;
    private final double kbAngle;
    private final double groundKbAngle;
    private final int stallTicks;
    private final double stallMinY;
    private final double plungeVelocity;
    private final double plungeGroundCheck;

    private final SoundEffect dunkSound;
    private final SoundEffect hitSound;
    private final VisualEffect dunkVisual;
    private final VisualEffect telegraphVisual;

    private int stallTicksLeft = 0;

    public FaultlineDunk(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.forwardOffset = Configs.requireDouble(this.config, "forward_offset");
        this.verticalOffset = Configs.requireDouble(this.config, "vertical_offset");
        this.kbAngle = Configs.requireDouble(this.config, "kb_angle");
        this.groundKbAngle = Configs.requireDouble(this.config, "ground_kb_angle");
        this.stallTicks = Configs.requireInt(this.config, "stall_ticks");
        this.stallMinY = Configs.requireDouble(this.config, "stall_min_y");
        this.plungeVelocity = Configs.requireDouble(this.config, "plunge_velocity");
        this.plungeGroundCheck = Configs.requireDouble(this.config, "plunge_ground_check");
        if (plungeVelocity < 0 || plungeGroundCheck <= 0) {
            throw new IllegalStateException("FaultlineDunk requires plunge_velocity >= 0 and plunge_ground_check > 0, got "
                    + plungeVelocity + " and " + plungeGroundCheck);
        }
        this.dunkSound = new SoundEffect(Configs.requireSection(this.config, "visuals.dunk_sound"));
        this.hitSound = new SoundEffect(Configs.requireSection(this.config, "visuals.hit_sound"));
        this.dunkVisual = new VisualEffect(Configs.requireSection(this.config, "visuals.dunk_visual"));
        this.telegraphVisual = new VisualEffect(Configs.requireSection(this.config, "visuals.telegraph_visual"));
    }

    @Override
    protected void onCast(Hero hero) {
        stallTicksLeft = stallTicks;
    }

    @Override
    protected void onWindupStart(Hero hero) {
        super.onWindupStart(hero);
        drawTelegraph(hero);
    }

    @Override
    protected void onTick(Hero hero) {
        if (isWindingUp()) drawTelegraph(hero);
        if (stallTicksLeft <= 0) return;
        if (hero.isRespawning() || hero.isEliminated() || hero.getController() == null) {
            stallTicksLeft = 0;
            return;
        }
        stallTicksLeft--;
        Vector vel = hero.getController().getVelocity();
        if (vel.getY() < stallMinY) {
            vel.setY(stallMinY);
            hero.getController().setVelocity(vel);
        }
    }

    /** Shows the dunk's hit sphere where it would land now, so it follows his aim through the windup. */
    private void drawTelegraph(Hero hero) {
        Vector horizontal = horizontalAim(hero);
        Location impactCenter = impactCenter(hero, horizontal);
        if (!PracticeManager.isWithinPracticeBounds(hero, impactCenter)) return;
        telegraphVisual.play(impactCenter, horizontal, radius, hero.getSkin().getId());
    }

    private static Vector horizontalAim(Hero hero) {
        Vector horizontal = hero.getController().getEyeLocation().getDirection().setY(0);
        if (horizontal.lengthSquared() < 1.0E-6) {
            return new Vector(1, 0, 0);
        }
        return horizontal.normalize();
    }

    private Location impactCenter(Hero hero, Vector horizontal) {
        return hero.getController().getEyeLocation()
                .add(horizontal.clone().multiply(forwardOffset))
                .add(0, verticalOffset, 0);
    }

    @Override
    public void perform(Hero hero) {
        LivingEntity self = hero.getController().getEntity();
        Vector horizontal = horizontalAim(hero);
        Location impactCenter = impactCenter(hero, horizontal);

        dunkSound.play(impactCenter, hero.getController());
        plungeIfOverFloor(hero);
        dunkVisual.play(impactCenter, horizontal, hero.getSkin().getId());

        if (!PracticeManager.isWithinPracticeBounds(hero, impactCenter)) return;

        Vector launchDir = horizontal.clone();
        Hitbox.sphere(impactCenter, radius)
                .exclude(self)
                .excludeTeammates(self)
                .filter(victim -> PracticeManager.isWithinPracticeBounds(hero, victim.getLocation()))
                .onHit(victim -> {
                    hitSound.play(victim.getEyeLocation(), hero.getController());
                    double angle = WallDetection.isGrounded(victim) ? groundKbAngle : kbAngle;
                    hit(hero, victim)
                            .damage(damage)
                            .knockback(knockback)
                            .direction(launchDir)
                            .pitch(angle)
                            .execute();
                })
                .check();
    }

    /** Ends the stall and sends Mr. Monster downward, but only when a real floor is below him. */
    private void plungeIfOverFloor(Hero hero) {
        if (plungeVelocity <= 0) return;
        if (!WallDetection.hasFloorBelow(hero.getController().getLocation(), plungeGroundCheck)) return;
        stallTicksLeft = 0;
        Vector vel = hero.getController().getVelocity();
        vel.setY(Math.min(vel.getY(), -plungeVelocity));
        hero.getController().setVelocity(vel);
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        stallTicksLeft = 0;
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        stallTicksLeft = 0;
    }
}
