package me.stolyy.heroes.ability.kit.flush;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.BodyPath;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Lightning Storm (SMASH, {@code type: lightningstorm}): for {@code active_duration} his {@link SpeedForce} bar stays
 * empty, and every dash and Speed Flurry leaves a line of lightning for {@code line.seconds}. An enemy touching one
 * is shocked, and an afterimage of him appears next to them and punches them {@code strike.delay} later. Each line
 * catches the same enemy once. Lines left at the end of the ultimate stay out their time.
 */
public class LightningStorm extends ActiveAbility {
    private static final double POINT_SPACING = 0.7;
    private static final double ZIGZAG = 0.3;
    private static final double IMAGE_DISTANCE = 1.8;
    private static final int IMAGE_LINGER_TICKS = 6;
    private static final int IMAGE_SPARKS = 10;

    private final int lineTicks;
    private final int armTicks;
    private final double lineRadius;
    private final double touchDamage;
    private final double flurryLength;
    private final int graceTicks;
    private final int drawInterval;
    private final int strikeDelayTicks;
    private final double strikeReach;
    private final double strikeDamage;
    private final double strikeKnockback;
    private final double strikeVerticalKnockback;
    private final VisualEffect lineVisual;
    private final SoundEffect touchSound;
    private final SoundEffect strikeSound;
    private final VisualEffect strikeVisual;

    private final List<Line> lines = new ArrayList<>();
    private final List<Strike> strikes = new ArrayList<>();
    private final Map<UUID, Integer> safeUntil = new HashMap<>();
    private int age;
    private boolean mirrored;

    private record Line(Location from, Vector direction, double length, int armsAt, int endsAt, Set<UUID> caught) {}

    private record Strike(LivingEntity victim, Location image, int at) {}

    public LightningStorm(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        ConfigurationSection line = Configs.requireSection(this.config, "line");
        this.lineTicks = ticks(line, "seconds");
        this.armTicks = ticks(line, "arm_time");
        this.lineRadius = Configs.requireDouble(line, "radius");
        this.touchDamage = Configs.requireDouble(line, "damage");
        this.flurryLength = Configs.requireDouble(line, "flurry_length");
        this.graceTicks = ticks(line, "victim_grace");
        ConfigurationSection strike = Configs.requireSection(this.config, "strike");
        this.strikeDelayTicks = ticks(strike, "delay");
        this.strikeReach = Configs.requireDouble(strike, "reach");
        this.strikeDamage = Configs.requireDouble(strike, "damage");
        this.strikeKnockback = Configs.requireDouble(strike, "knockback");
        this.strikeVerticalKnockback = Configs.requireDouble(strike, "vertical_knockback");
        this.drawInterval = Configs.requireInt(this.config, "visuals.line_interval_ticks");
        if (drawInterval < 1) throw new IllegalStateException("Lightning Storm line_interval_ticks must be >= 1, got " + drawInterval);
        this.lineVisual = VisualEffect.optional(this.config, "visuals.line_visual");
        this.touchSound = SoundEffect.optional(this.config, "visuals.touch_sound");
        this.strikeSound = SoundEffect.optional(this.config, "visuals.strike_sound");
        this.strikeVisual = VisualEffect.optional(this.config, "visuals.strike_visual");
    }

    private static int ticks(ConfigurationSection config, String key) {
        return (int) Math.round(Configs.requireDouble(config, key) * Heroes.TICKS_PER_SECOND);
    }

    @Override
    protected void onActivate(Hero hero) {
        hero.getEnergy().setEnergy(0);
    }

    @Override
    public void onAbilityUse(Hero hero, Ability ability) {
        if (!isActive() || ability.getType() != AbilityType.SECONDARY) return;
        Location center = hero.getController().getCenter();
        Vector aim = hero.getController().getLocation().getDirection().normalize();
        leaveLine(center, center.clone().add(aim.multiply(flurryLength)));
    }

    /** A dash of his is over: {@code from} and {@code to} are where his feet were. */
    void onDash(Location from, Location to) {
        if (!isActive()) return;
        leaveLine(from.clone().add(0, BodyPath.HEIGHT / 2, 0), to.clone().add(0, BodyPath.HEIGHT / 2, 0));
    }

    private void leaveLine(Location from, Location to) {
        Vector along = to.toVector().subtract(from.toVector());
        double length = along.length();
        if (length < POINT_SPACING) return;
        lines.add(new Line(from, along.multiply(1.0 / length), length, age + armTicks, age + lineTicks, new HashSet<>()));
    }

    @Override
    protected void onAlwaysTick(Hero hero) {
        age++;
        lines.removeIf(line -> age > line.endsAt());
        // A hit can end the game, which clears both lists while they are being walked.
        for (Line line : List.copyOf(lines)) {
            if (age % drawInterval == 0) draw(hero, line);
            if (age >= line.armsAt() && lines.contains(line)) shock(hero, line);
        }
        for (Strike strike : List.copyOf(strikes)) {
            if (age >= strike.at() && strikes.remove(strike)) punch(hero, strike);
        }
    }

    private void draw(Hero hero, Line line) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (double at = 0; at <= line.length(); at += POINT_SPACING) {
            Location point = line.from().clone().add(line.direction().clone().multiply(at))
                    .add(random.nextDouble(-ZIGZAG, ZIGZAG), random.nextDouble(-ZIGZAG, ZIGZAG), random.nextDouble(-ZIGZAG, ZIGZAG));
            lineVisual.play(point, hero.getSkin().getId());
        }
    }

    private void shock(Hero hero, Line line) {
        LivingEntity self = hero.getController().getEntity();
        for (LivingEntity victim : Hitbox.box(line.from(), line.direction(), lineRadius * 2, lineRadius * 2, line.length())
                .exclude(self)
                .excludeTeammates(self)
                .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                .filter(v -> !line.caught().contains(v.getUniqueId()))
                .filter(v -> safeUntil.getOrDefault(v.getUniqueId(), 0) <= age)
                .get()) {
            line.caught().add(victim.getUniqueId());
            safeUntil.put(victim.getUniqueId(), age + graceTicks);
            touchSound.play(victim.getEyeLocation(), hero.getController());
            strikes.add(new Strike(victim, spawnImage(hero, victim, line), age + strikeDelayTicks));
            hit(hero, victim).damage(touchDamage).execute();
        }
    }

    /** Puts his afterimage beside the line, looking at {@code victim}. */
    private Location spawnImage(Hero hero, LivingEntity victim, Line line) {
        mirrored = !mirrored;
        Vector side = new Vector(-line.direction().getZ(), 0, line.direction().getX());
        if (side.lengthSquared() < 1.0E-6) side = new Vector(1, 0, 0);
        side.normalize().multiply(mirrored ? IMAGE_DISTANCE : -IMAGE_DISTANCE);
        Location at = victim.getLocation().add(side);
        at.setDirection(side.clone().multiply(-1));
        Afterimage.spawnAt(hero, at, strikeDelayTicks + IMAGE_LINGER_TICKS, mirrored, IMAGE_SPARKS);
        return at;
    }

    private void punch(Hero hero, Strike strike) {
        LivingEntity victim = strike.victim();
        if (!victim.isValid() || !Hitbox.isAlive(victim) || !victim.getWorld().equals(strike.image().getWorld())
                || victim.getLocation().distance(strike.image()) > strikeReach
                || !GameManager.canTarget(hero.getController().getEntity(), victim)) return;
        strikeSound.play(victim.getEyeLocation(), hero.getController());
        strikeVisual.play(victim.getEyeLocation(), hero.getSkin().getId());
        hit(hero, victim)
                .damage(strikeDamage)
                .knockback(strikeKnockback)
                .verticalKnockback(strikeVerticalKnockback)
                .fromLocation(strike.image())
                .execute();
    }

    private void clear() {
        lines.clear();
        strikes.clear();
        safeUntil.clear();
    }

    @Override
    protected void onActiveDeath(Hero hero) {
        clear();
    }

    @Override
    protected void onActiveOwnerLost(Hero hero) {
        clear();
        Afterimage.clearFor(hero);
    }
}
