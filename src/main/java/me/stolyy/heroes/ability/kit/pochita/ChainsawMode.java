package me.stolyy.heroes.ability.kit.pochita;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.template.ActiveAbility;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.physics.Hitbox;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import me.stolyy.heroes.vfx.effect.VisualEffect;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Chainsaw Mode (SMASH, {@code type: chainsawmode}): for its duration Pokita's body is a hitbox that cuts
 * whoever touches him, every jab lands a second, weaker hit, and Chain Rush throws more chains that hit more
 * often. His body doesn't cut during a Chain Rush. Speed and knockback taken are {@code modifiers:}.
 */
public class ChainsawMode extends ActiveAbility {
    private final double contactRadius;
    private final int contactInterval;
    private final double contactDamage;
    private final double contactKnockback;
    private final double secondHitDamage;
    private final int secondHitDelay;
    private final int rushChainsPerTick;
    private final int rushRehitTicks;
    private final int sawInterval;
    private final SoundEffect sawSound;
    private final VisualEffect sawVisual;
    private final SoundEffect contactSound;
    private final SoundEffect secondHitSound;

    private final Map<UUID, Integer> lastContact = new HashMap<>();
    private final List<SecondHit> secondHits = new ArrayList<>();
    private int age;

    private record SecondHit(LivingEntity victim, int dueAt) {}

    public ChainsawMode(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        ConfigurationSection contact = Configs.requireSection(this.config, "contact");
        this.contactRadius = Configs.requireDouble(contact, "radius");
        this.contactInterval = (int) Math.round(Configs.requireDouble(contact, "interval") * Heroes.TICKS_PER_SECOND);
        this.contactDamage = Configs.requireDouble(contact, "damage");
        this.contactKnockback = Configs.requireDouble(contact, "knockback");
        ConfigurationSection second = Configs.requireSection(this.config, "second_hit");
        this.secondHitDamage = Configs.requireDouble(second, "damage");
        this.secondHitDelay = Configs.requireInt(second, "delay_ticks");
        ConfigurationSection rush = Configs.requireSection(this.config, "chain_rush");
        this.rushChainsPerTick = Configs.requireInt(rush, "per_tick");
        this.rushRehitTicks = Configs.requireInt(rush, "rehit_ticks");
        this.sawInterval = Configs.requireInt(this.config, "saw_interval");
        this.sawSound = SoundEffect.optional(this.config, "visuals.saw_sound");
        this.sawVisual = VisualEffect.optional(this.config, "visuals.saw_visual");
        this.contactSound = SoundEffect.optional(this.config, "visuals.contact_sound");
        this.secondHitSound = SoundEffect.optional(this.config, "visuals.second_hit_sound");
    }

    @Override
    protected void onActivate(Hero hero) {
        lastContact.clear();
        hero.requireAbility(ChainRev.class).setChains(rushChainsPerTick, rushRehitTicks);
    }

    @Override
    protected void onDeactivate(Hero hero) {
        hero.requireAbility(ChainRev.class).resetChains();
    }

    @Override
    public void onJabHit(Hero hero, LivingEntity victim) {
        if (isActive()) secondHits.add(new SecondHit(victim, age + secondHitDelay));
    }

    @Override
    protected void onActiveTick(Hero hero) {
        if (hero.isRespawning() || hero.requireAbility(ChainRev.class).isActive()) return;
        Location center = hero.getController().getCenter();
        if (age % sawInterval == 0) {
            sawSound.play(center, hero.getController());
            sawVisual.play(center);
        }
        LivingEntity self = hero.getController().getEntity();
        for (LivingEntity victim : Hitbox.sphere(center, contactRadius)
                .exclude(self)
                .excludeTeammates(self)
                .checkWalls(true)
                .filter(v -> PracticeManager.isWithinPracticeBounds(hero, v.getLocation()))
                .get()) {
            Integer last = lastContact.get(victim.getUniqueId());
            if (last != null && age - last < contactInterval) continue;
            lastContact.put(victim.getUniqueId(), age);
            contactSound.play(victim.getEyeLocation(), hero.getController());
            hit(hero, victim).damage(contactDamage).knockback(contactKnockback).fromLocation(center).execute();
            if (!isActive()) return;
        }
    }

    // Runs past the ult's end too, so a jab that landed in time still gets its second hit.
    @Override
    protected void onAlwaysTick(Hero hero) {
        age++;
        if (secondHits.isEmpty()) return;
        LivingEntity self = hero.getController().getEntity();
        for (SecondHit second : List.copyOf(secondHits)) {
            if (age < second.dueAt()) continue;
            secondHits.remove(second);
            LivingEntity victim = second.victim();
            if (!victim.isValid() || !Hitbox.isAlive(victim) || !GameManager.canTarget(self, victim)) continue;
            secondHitSound.play(victim.getEyeLocation(), hero.getController());
            hit(hero, victim).damage(secondHitDamage).execute();
        }
    }

    @Override
    protected void onActiveDeath(Hero hero) {
        secondHits.clear();
    }

    @Override
    protected void onActiveOwnerLost(Hero hero) {
        secondHits.clear();
    }
}
