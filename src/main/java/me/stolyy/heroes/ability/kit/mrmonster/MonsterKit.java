package me.stolyy.heroes.ability.kit.mrmonster;

import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.ability.template.ProteanAbility;
import me.stolyy.heroes.hero.Hero;
import org.bukkit.Location;

import java.util.Optional;

/** What Mr. Monster is in the middle of, for the abilities that must not overlap, whichever slots they sit in. */
final class MonsterKit {
    private MonsterKit() {}

    static boolean isLeaping(Hero hero) {
        return hero.findAbility(MonsterLeap.class).map(MonsterLeap::isActive).orElse(false);
    }

    /** True from the press of a midair Faultline until its strike, or until the dive it became has ended. */
    static boolean isDunking(Hero hero) {
        return find(hero, FaultlineDunk.class).map(FaultlineDunk::isBusy).orElse(false);
    }

    /**
     * True while a midair move is on its way: a midair Faultline as in {@link #isDunking}, a clap until his hands
     * meet, or the hand slam that ends a launch until it strikes. Nothing else of his may start in that time,
     * except that Rampage calls off the hand slam.
     */
    static boolean isStriking(Hero hero) {
        return isDunking(hero)
                || isClapping(hero)
                || find(hero, MonsterLaunch.class).map(BaseAbility::isWindingUp).orElse(false);
    }

    /** True from the press of a clap until his hands meet. */
    static boolean isClapping(Hero hero) {
        return find(hero, MonsterClap.class).map(BaseAbility::isWindingUp).orElse(false);
    }

    /** Rampage starts: a launch he is still flying is over, and so is the hand slam that would have ended it. */
    static void takeOverLaunch(Hero hero) {
        find(hero, MonsterLaunch.class).ifPresent(MonsterLaunch::takeOver);
    }

    /** One of his abilities, in a slot of its own or as a form of Faultline. */
    private static <T extends BaseAbility> Optional<T> find(Hero hero, Class<T> type) {
        return hero.findAbility(type).or(() -> hero.findAbility(ProteanAbility.class)
                .flatMap(faultline -> faultline.findForm(type)));
    }

    static void plantEcho(Hero hero, Location location) {
        hero.findAbility(SeismicEcho.class).ifPresent(echo -> echo.plantFracture(hero, location));
    }
}
