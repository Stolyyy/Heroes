package me.stolyy.heroes.progression;

import me.stolyy.heroes.progression.PlayerStats.HeroSummary;

import java.util.function.ToDoubleBiFunction;

/** Orders a player can put the hero menu in. Every key but {@link #NAME} ranks higher values first; ties go by name. */
public enum HeroSort {
    NAME((stats, hero) -> 0),
    LEVEL((stats, hero) -> stats.getHeroLevelValue(hero) + levelProgress(stats, hero)),
    CLOSEST_LEVEL((stats, hero) -> -xpToNextLevel(stats, hero)),
    WINS((stats, hero) -> stats.summarizeHero(hero, null).wins()),
    WIN_LOSS((stats, hero) -> {
        HeroSummary summary = stats.summarizeHero(hero, null);
        return ratio(summary.wins(), summary.losses());
    }),
    KILL_DEATH((stats, hero) -> {
        HeroSummary summary = stats.summarizeHero(hero, null);
        return ratio(summary.kills(), summary.deaths());
    }),
    KILLS((stats, hero) -> stats.summarizeHero(hero, null).kills());

    private final ToDoubleBiFunction<PlayerStats, String> key;

    HeroSort(ToDoubleBiFunction<PlayerStats, String> key) {
        this.key = key;
    }

    public double keyOf(PlayerStats stats, String heroName) {
        return key.applyAsDouble(stats, heroName);
    }

    public HeroSort next() {
        return values()[(ordinal() + 1) % values().length];
    }

    public HeroSort previous() {
        return values()[(ordinal() + values().length - 1) % values().length];
    }

    private static double ratio(int won, int lost) {
        return won / (double) Math.max(1, lost);
    }

    /** XP still missing for the next level; a maxed hero has no next level and ranks last. */
    private static double xpToNextLevel(PlayerStats stats, String heroName) {
        HeroLevel level = stats.getHeroLevel(heroName);
        int required = ProgressionConfig.getXpForLevel(level.level());
        return required == Integer.MAX_VALUE ? Double.MAX_VALUE : required - level.xp();
    }

    /** Share of the current level done, 0 to just under 1; 0 at the level cap. */
    private static double levelProgress(PlayerStats stats, String heroName) {
        HeroLevel level = stats.getHeroLevel(heroName);
        int required = ProgressionConfig.getXpForLevel(level.level());
        return required == Integer.MAX_VALUE ? 0 : Math.min(0.999, level.xp() / (double) required);
    }
}
