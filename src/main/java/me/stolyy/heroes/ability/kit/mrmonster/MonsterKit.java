package me.stolyy.heroes.ability.kit.mrmonster;

import me.stolyy.heroes.ability.template.ProteanAbility;
import me.stolyy.heroes.hero.Hero;
import org.bukkit.Location;

/** What Mr. Monster is in the middle of, for the abilities that must not overlap, whichever slots they sit in. */
final class MonsterKit {
    private MonsterKit() {}

    static boolean isLeaping(Hero hero) {
        return hero.findAbility(MonsterLeap.class).map(MonsterLeap::isActive).orElse(false);
    }

    /** True from the press of a midair Faultline until its strike, or until the dive it became has ended. */
    static boolean isDunking(Hero hero) {
        return hero.findAbility(ProteanAbility.class)
                .flatMap(faultline -> faultline.findForm(FaultlineDunk.class))
                .map(FaultlineDunk::isBusy)
                .orElse(false);
    }

    static void plantEcho(Hero hero, Location location) {
        hero.findAbility(SeismicEcho.class).ifPresent(echo -> echo.plantFracture(hero, location));
    }
}
