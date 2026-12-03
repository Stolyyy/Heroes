package me.stolyy.heroes.ability.kit.flush;

import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.ability.AbilityType;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.ParticleBuilder;
import me.stolyy.heroes.vfx.effect.SoundEffect;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.LivingEntity;

/**
 * Speed Burst (TICK passive). Landing hits builds stacks of {@code speed_per_stack} movement
 * speed, up to {@code max_stacks}:
 * <ul>
 *   <li>every {@code ability_hits_per_stack} primary/secondary hits (bolt, dash, barrage punch)</li>
 *   <li>every {@code jabs_per_stack} jabs</li>
 * </ul>
 * Stacks wear off one at a time: {@code decay_interval} after the last stack was gained the top
 * stack drops, then another every {@code decay_interval}. Gaining a stack (even at max) resets
 * the countdown.
 */
public class SpeedBurst extends BaseAbility {
    private final int abilityHitsPerStack;
    private final int jabsPerStack;
    private final double speedPerStack;
    private final int maxStacks;
    private final long decayIntervalMs;
    private final SoundEffect stackSound;

    private int abilityHits;
    private int jabs;
    private int stacks;
    private long nextDecayAt;
    private int age;

    public SpeedBurst(ConfigurationSection config, HeroSkin skin) {
        super(config, skin);
        this.abilityHitsPerStack = Math.max(1, Configs.requireInt(this.config, "ability_hits_per_stack"));
        this.jabsPerStack = Math.max(1, Configs.requireInt(this.config, "jabs_per_stack"));
        this.speedPerStack = Configs.requireDouble(this.config, "speed_per_stack");
        this.maxStacks = Configs.requireInt(this.config, "max_stacks");
        this.decayIntervalMs = (long) (Configs.requireDouble(this.config, "decay_interval") * 1000);
        this.stackSound = SoundEffect.optional(this.config, "visuals.stack_sound");
    }

    @Override
    public void perform(Hero hero) {
        // TICK passive: never cast.
    }

    public int stacks() { return stacks; }

    @Override
    public void onJabHit(Hero hero, LivingEntity victim) {
        if (++jabs < jabsPerStack) return;
        jabs = 0;
        gainStack(hero);
    }

    @Override
    public void onAbilityHit(Hero hero, Ability ability, LivingEntity victim) {
        super.onAbilityHit(hero, ability, victim);
        if (ability.getType() != AbilityType.PRIMARY && ability.getType() != AbilityType.SECONDARY) return;
        if (++abilityHits < abilityHitsPerStack) return;
        abilityHits = 0;
        gainStack(hero);
    }

    private void gainStack(Hero hero) {
        Controller controller = hero.getController();
        if (controller == null || controller.getEntity() == null) return;
        if (stacks < maxStacks) {
            stacks++;
            apply(hero);
            stackSound.play(controller.getLocation(), controller);
        }
        nextDecayAt = System.currentTimeMillis() + decayIntervalMs;
    }

    private void apply(Hero hero) {
        Controller controller = hero.getController();
        if (controller == null) return;
        if (stacks > 0) hero.getAttributes().addSpeedMultiplier(controller, this, 1.0 + speedPerStack * stacks);
        else hero.getAttributes().removeSpeedModifier(controller, this);
    }

    @Override
    protected void onTick(Hero hero) {
        if (stacks == 0) return;
        long now = System.currentTimeMillis();
        if (now >= nextDecayAt) {
            stacks--;
            apply(hero);
            nextDecayAt = now + decayIntervalMs;
            if (stacks == 0) {
                abilityHits = 0;
                jabs = 0;
                return;
            }
        }
        if (++age % Math.max(1, 6 - stacks) == 0) {
            Controller controller = hero.getController();
            if (controller == null || controller.getEntity() == null) return;
            Location at = controller.getLocation().add(0, 0.2, 0);
            ParticleBuilder.of(Particle.ELECTRIC_SPARK)
                    .count(stacks)
                    .offset(0.25, 0.1, 0.25)
                    .extra(0.02)
                    .spawn(at);
        }
    }

    @Override
    public void onDeath(Hero hero) {
        super.onDeath(hero);
        reset(hero);
    }

    @Override
    public void onOwnerLost(Hero hero) {
        super.onOwnerLost(hero);
        reset(hero);
    }

    private void reset(Hero hero) {
        stacks = 0;
        abilityHits = 0;
        jabs = 0;
        if (hero.getController() != null) {
            hero.getAttributes().removeSpeedModifier(hero.getController(), this);
        }
    }
}
