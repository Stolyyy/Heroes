package me.stolyy.heroes.ability.kit.sato;

import me.stolyy.heroes.ability.Cooldown;
import me.stolyy.heroes.hero.Hero;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

import java.util.Locale;

/**
 * Sato's action bar: gear, name and time left of each orb, where a full bar is the longest an orb can
 * live. An orb that is gone shows its cooldown refilling in gray, and a green bar once it can be cast.
 * The steered orb has a bold white name and lit gear arrows. A Blurple takes the place of both orbs.
 */
final class SatoOrbBar {
    private static final String GAP = "     ";
    private static final String BLOCK = "■";
    private static final String ARROW = "▶";
    private static final String PARKED = "⏸";

    private SatoOrbBar() {}

    static Component render(Hero hero) {
        Combinatorics combinatorics = SatoOrbAbility.combinatorics(hero);
        FourEyes ultimate = SatoOrbAbility.fourEyes(hero);
        int blocks = combinatorics.barBlocks();
        SatoOrbAbility.OrbInstance blurple = combinatorics.recastableBlurple();

        if (ultimate.isActive()) {
            Component bar = blurple != null
                    ? orb(blurple, blocks)
                    : cooldown(combinatorics.blurple().getName(), ultimate.blurpleCooldown(), blocks);
            double seconds = ultimate.getCooldownObject().getActiveTimeRemaining() / 1000.0;
            return Component.textOfChildren(bar, Component.text(GAP), Component.text(
                    String.format(Locale.ROOT, "%s %.1fs", ultimate.getName(), seconds), NamedTextColor.LIGHT_PURPLE));
        }
        if (blurple != null && (combinatorics.isMergedBlurpleActive() || combinatorics.isSteeringBlurple())) {
            return orb(blurple, blocks);
        }
        return Component.textOfChildren(
                colour(hero.requireAbility(Bloo.class), blocks),
                Component.text(GAP),
                colour(hero.requireAbility(Radd.class), blocks));
    }

    private static Component colour(SatoColourOrb ability, int blocks) {
        SatoOrbAbility.OrbInstance orb = ability.activeOrb();
        return orb != null ? orb(orb, blocks) : cooldown(ability.getName(), ability.getCooldownObject(), blocks);
    }

    private static Component orb(SatoOrbAbility.OrbInstance orb, int blocks) {
        Component name = orb.isGuided()
                ? Component.text(orb.ability().getName(), NamedTextColor.WHITE, TextDecoration.BOLD)
                : Component.text(orb.ability().getName(), NamedTextColor.GRAY);
        int lit = (int) Math.ceil(orb.lifeFraction() * blocks);
        return Component.textOfChildren(mark(orb), Component.text(" "), name, Component.text(" "),
                bar(lit, blocks, orb.ability().barColor()));
    }

    private static Component mark(SatoOrbAbility.OrbInstance orb) {
        if (orb.isParked()) return Component.text(PARKED, NamedTextColor.GRAY);
        int gear = orb.gear().ordinal() + 1;
        return Component.textOfChildren(
                Component.text(ARROW.repeat(gear), orb.isGuided() ? NamedTextColor.YELLOW : NamedTextColor.GRAY),
                Component.text(ARROW.repeat(SatoGear.values().length - gear), NamedTextColor.DARK_GRAY));
    }

    private static Component cooldown(String name, Cooldown cooldown, int blocks) {
        boolean ready = cooldown.isReady(0);
        int refilled = (int) ((1.0f - cooldown.getVisualProgress(0)) * blocks);
        return Component.textOfChildren(Component.text(name + " ", ready ? NamedTextColor.WHITE : NamedTextColor.GRAY),
                bar(ready ? blocks : refilled, blocks, ready ? NamedTextColor.GREEN : NamedTextColor.GRAY));
    }

    private static Component bar(int lit, int blocks, TextColor color) {
        return Component.textOfChildren(
                Component.text(BLOCK.repeat(lit), color),
                Component.text(BLOCK.repeat(blocks - lit), NamedTextColor.DARK_GRAY));
    }
}
