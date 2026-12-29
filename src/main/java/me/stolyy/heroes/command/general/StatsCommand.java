package me.stolyy.heroes.command.general;

import me.stolyy.heroes.command.HeroesCommand;
import me.stolyy.heroes.command.TabComplete;
import me.stolyy.heroes.game.GameMode;
import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.progression.AbilityStats;
import me.stolyy.heroes.progression.HeroLevel;
import me.stolyy.heroes.progression.ModeStats;
import me.stolyy.heroes.progression.PlayerStats;
import me.stolyy.heroes.progression.PlayerStatsManager;
import me.stolyy.heroes.progression.StatsFormat;
import me.stolyy.heroes.vfx.ui.ChatPanel;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * {@code /stats <player> [hero] [gamemode] [ability]} — progression rundowns at every depth of
 * the stats model (player → mode → hero → ability). Filter tokens after the player name are
 * classified by what they match (gamemode, then hero, then ability), so both
 * {@code /stats X karakot 1v1} and orders with the ability last work naturally. Ability names
 * with spaces are typed with underscores ({@code blazing_deagle}).
 */
public class StatsCommand extends HeroesCommand {

    private static final int TOP_ABILITIES = 4;
    /** Second argument that lists every hero the player has used. */
    private static final String HERO_LIST = "heroes";

    private record Filters(GameMode mode, String hero, String ability, String unrecognized) {}

    public StatsCommand() {
        super("stats", "Show a player's stats",
                "/stats [player] [hero|heroes] [gamemode] [ability]",
                List.of(), null, false);
    }

    @Override
    protected void execute(CommandSender sender, String[] args) {
        if (args.length == 0) {
            if (sender instanceof Player self) sendOverview(self, PlayerStatsManager.getStats(self), self.getName());
            else sendUsage(sender);
            return;
        }

        PlayerStats stats = PlayerStatsManager.lookupByName(args[0]);
        if (stats == null) {
            sender.sendMessage(Component.text("No stats found for " + args[0] + ".", NamedTextColor.RED));
            return;
        }
        String displayName = StatsFormat.displayName(stats, args[0]);

        if (args.length == 2 && args[1].equalsIgnoreCase(HERO_LIST)) {
            sendHeroList(sender, stats, displayName);
            return;
        }

        Filters filters = parseFilters(args, args.length, sender.isOp());
        if (filters.unrecognized() != null) {
            sender.sendMessage(Component.text("Unrecognized argument: " + filters.unrecognized(), NamedTextColor.RED));
            return;
        }
        if (filters.ability() != null && filters.hero() == null) {
            sender.sendMessage(Component.text("Specify the hero before the ability.", NamedTextColor.RED));
            return;
        }

        if (filters.ability() != null) sendAbilityView(sender, stats, displayName, filters.hero(), filters.mode(), filters.ability());
        else if (filters.hero() != null) sendHeroView(sender, stats, displayName, filters.hero(), filters.mode());
        else if (filters.mode() != null) sendModeView(sender, stats, displayName, filters.mode());
        else sendOverview(sender, stats, displayName);
    }

    private static Filters parseFilters(String[] args, int endExclusive, boolean includeAdminOnly) {
        GameMode mode = null;
        String hero = null;
        String ability = null;
        for (int i = 1; i < endExclusive; i++) {
            String token = args[i];
            Optional<GameMode> parsedMode = GameMode.fromToken(token);
            String heroId = HeroConfig.resolve(token);
            if (mode == null && parsedMode.isPresent()) {
                mode = parsedMode.get();
            } else if (hero == null && HeroConfig.exists(heroId) && (includeAdminOnly || !HeroConfig.isAdminOnly(heroId))) {
                hero = heroId;
            } else if (ability == null) {
                ability = token;
            } else {
                return new Filters(mode, hero, ability, token);
            }
        }
        return new Filters(mode, hero, ability, null);
    }

    // -----------------------------------------------------------------------
    // Views
    // -----------------------------------------------------------------------

    private void sendOverview(CommandSender sender, PlayerStats stats, String name) {
        sender.sendMessage(ChatPanel.header(name));
        sender.sendMessage(ChatPanel.row("Smash Level", ChatPanel.value(stats.smashLevel() + " ✫", ChatPanel.LEVEL)));
        sender.sendMessage(ChatPanel.row("Tokens", ChatPanel.value(stats.getTokenBalance(), NamedTextColor.WHITE)));
        sender.sendMessage(ChatPanel.row("Elo", Stream.of(GameMode.values()).filter(GameMode::hasElo)
                .map(mode -> Component.text(mode.displayName() + " ", NamedTextColor.GRAY)
                        .append(ChatPanel.value(stats.getElo(mode), ChatPanel.ELO)))
                .toList()));
        sender.sendMessage(recordRow(stats.totalWins(), stats.totalLosses()));
        sender.sendMessage(killsRow(stats.totalKills(), stats.totalDeaths()));
        sender.sendMessage(damageRow(stats.totalDamage(), stats.totalVoidDamage()));
        sender.sendMessage(ChatPanel.row("Most played", heroLinks(name, stats.gamesPerHero(), 3, null)));
        sender.sendMessage(modeButtons(name, null, null, true));
    }

    private void sendModeView(CommandSender sender, PlayerStats stats, String name, GameMode mode) {
        sender.sendMessage(ChatPanel.header(name + " in " + mode.displayName()));
        ModeStats modeStats = stats.getModeStats(mode);
        if (mode.hasElo()) sender.sendMessage(ChatPanel.row("Elo", ChatPanel.value(stats.getElo(mode), ChatPanel.ELO)));
        sender.sendMessage(recordRow(modeStats.totalWins(), modeStats.totalLosses()));
        sender.sendMessage(killsRow(modeStats.totalKills(), modeStats.totalDeaths()));
        sender.sendMessage(damageRow(modeStats.totalDamage(), modeStats.totalVoidDamage()));
        Map<String, Integer> games = new HashMap<>();
        modeStats.heroStats().forEach((hero, progress) -> games.put(hero, progress.wins() + progress.losses()));
        sender.sendMessage(ChatPanel.row("Most played", heroLinks(name, games, 5, mode)));
        sender.sendMessage(modeButtons(name, null, mode, true));
    }

    /** Every hero the player has used, most played first; each opens that hero's stats. */
    private void sendHeroList(CommandSender sender, PlayerStats stats, String name) {
        sender.sendMessage(ChatPanel.header(name + "'s heroes"));
        sender.sendMessage(ChatPanel.row("Games", heroLinks(name, stats.gamesPerHero(), Integer.MAX_VALUE, null)));
        sender.sendMessage(modeButtons(name, null, null, false));
    }

    private void sendHeroView(CommandSender sender, PlayerStats stats, String name, String hero, GameMode mode) {
        sender.sendMessage(ChatPanel.header(name + " as " + HeroConfig.formatName(hero)
                + (mode != null ? " in " + mode.displayName() : "")));

        HeroLevel level = stats.getHeroLevel(hero);
        sender.sendMessage(ChatPanel.row("Level", ChatPanel.hover(ChatPanel.value(level.level(), ChatPanel.LEVEL),
                ChatPanel.count(level.xp(), ChatPanel.LEVEL, "XP into this level"))));

        PlayerStats.HeroSummary summary = stats.summarizeHero(hero, mode);
        sender.sendMessage(recordRow(summary.wins(), summary.losses()));
        sender.sendMessage(killsRow(summary.kills(), summary.deaths()));
        sender.sendMessage(damageRow(summary.damage(), summary.voidDamage()));
        List<Component> abilities = summary.abilities().entrySet().stream()
                .sorted(Map.Entry.comparingByValue(Comparator.comparingDouble(AbilityStats::damage).reversed()))
                .limit(TOP_ABILITIES)
                .map(entry -> ChatPanel.hover(Component.text(entry.getKey(), NamedTextColor.WHITE),
                        ChatPanel.count(StatsFormat.round(entry.getValue().damage()), ChatPanel.DAMAGE, "damage"),
                        ChatPanel.count(entry.getValue().kills(), ChatPanel.KILLS, "kills")))
                .toList();
        sender.sendMessage(ChatPanel.row("Top abilities", orNone(abilities)));
        sender.sendMessage(modeButtons(name, hero, mode, true));
    }

    private void sendAbilityView(CommandSender sender, PlayerStats stats, String name,
                                 String hero, GameMode mode, String abilityToken) {
        PlayerStats.AbilityLookup result = stats.lookupAbility(hero, mode, abilityToken);
        if (result.matchedKey() == null) {
            sender.sendMessage(Component.text("No recorded stats for '" + abilityToken + "' on "
                    + HeroConfig.formatName(hero) + ". Recorded: "
                    + (result.available().isEmpty() ? "none" : String.join(", ", result.available())), NamedTextColor.RED));
            return;
        }

        sender.sendMessage(ChatPanel.header(name + "'s " + result.matchedKey()
                + (mode != null ? " in " + mode.displayName() : "")));
        sender.sendMessage(ChatPanel.row("Kills", ChatPanel.value(result.stats().kills(), ChatPanel.KILLS)));
        sender.sendMessage(damageRow(result.stats().damage(), result.stats().voidDamage()));
        sender.sendMessage(ChatPanel.buttons(
                ChatPanel.button("Back to " + HeroConfig.formatName(hero), statsCommand(name, hero, mode))));
    }

    // -----------------------------------------------------------------------
    // Rows
    // -----------------------------------------------------------------------

    private static Component recordRow(int wins, int losses) {
        int games = wins + losses;
        String winRate = games == 0 ? "-" : Math.round(100.0 * wins / games) + "%";
        return ChatPanel.hover(ChatPanel.row("Record",
                        ChatPanel.count(wins, ChatPanel.WINS, "wins"),
                        ChatPanel.count(losses, ChatPanel.LOSSES, "losses")),
                ChatPanel.row("Win rate", ChatPanel.value(winRate, ChatPanel.WINS)),
                ChatPanel.row("Games", ChatPanel.value(games, NamedTextColor.WHITE)));
    }

    private static Component killsRow(int kills, int deaths) {
        return ChatPanel.hover(ChatPanel.row("Combat",
                        ChatPanel.count(kills, ChatPanel.KILLS, "kills"),
                        ChatPanel.count(deaths, ChatPanel.DEATHS, "deaths")),
                ChatPanel.row("K/D", ChatPanel.value(StatsFormat.kd(kills, deaths), ChatPanel.KILLS)));
    }

    private static Component damageRow(double damage, double voidDamage) {
        return ChatPanel.hover(ChatPanel.row("Damage", ChatPanel.value(StatsFormat.round(damage), ChatPanel.DAMAGE)),
                ChatPanel.row("Void damage", ChatPanel.value(StatsFormat.round(voidDamage), ChatPanel.DAMAGE)));
    }

    /** The {@code limit} most played heroes with their game counts, each linking to that hero's stats. */
    private static List<Component> heroLinks(String name, Map<String, Integer> games, int limit, @Nullable GameMode mode) {
        return orNone(games.entrySet().stream()
                .filter(entry -> entry.getValue() > 0)
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .limit(limit)
                .map(entry -> ChatPanel.link(ChatPanel.value(HeroConfig.formatName(entry.getKey()), NamedTextColor.WHITE)
                        .append(Component.text(" " + entry.getValue(), NamedTextColor.GRAY)),
                        statsCommand(name, entry.getKey(), mode)))
                .toList());
    }

    private static List<Component> orNone(List<Component> values) {
        return values.isEmpty() ? List.of(Component.text("none yet", NamedTextColor.DARK_GRAY)) : values;
    }

    /** Buttons to the same view in every other mode, back to the overview, and to the hero list. */
    private static Component modeButtons(String name, @Nullable String hero, @Nullable GameMode current, boolean heroList) {
        List<Component> buttons = new ArrayList<>();
        if (hero != null || current != null || !heroList) buttons.add(ChatPanel.button("Overview", statsCommand(name, null, null)));
        if (hero != null && current != null) buttons.add(ChatPanel.button("All modes", statsCommand(name, hero, null)));
        for (GameMode mode : GameMode.values()) {
            if (mode != current) buttons.add(ChatPanel.button(mode.displayName(), statsCommand(name, hero, mode)));
        }
        if (heroList) buttons.add(ChatPanel.button("Heroes", "/stats " + name + " " + HERO_LIST));
        return ChatPanel.buttons(buttons);
    }

    private static String statsCommand(String name, @Nullable String hero, @Nullable GameMode mode) {
        return "/stats " + name + (hero != null ? " " + HeroConfig.commandName(hero) : "") + (mode != null ? " " + mode.token() : "");
    }

    // -----------------------------------------------------------------------
    // Tab completion
    // -----------------------------------------------------------------------

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        if (args.length == 1) {
            return TabComplete.onlinePlayers(args[0]);
        }

        boolean isOp = sender.isOp();
        Filters seen = parseFilters(args, args.length - 1, isOp);
        List<String> options = new ArrayList<>();
        if (seen.mode() == null) options.addAll(GameMode.tokens());
        if (args.length == 2) options.add(HERO_LIST);
        if (seen.hero() == null) {
            for (String name : HeroConfig.getAvailableNames()) {
                if (isOp || !HeroConfig.isAdminOnly(name)) options.add(HeroConfig.commandName(name));
            }
        } else if (seen.ability() == null) {
            options.addAll(HeroConfig.abilityDisplayNames(seen.hero()));
        }
        return TabComplete.startsWith(options, args[args.length - 1]);
    }
}
