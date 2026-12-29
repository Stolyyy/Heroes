package me.stolyy.heroes.command.general;

import me.stolyy.heroes.command.HeroesCommand;
import me.stolyy.heroes.command.TabComplete;
import me.stolyy.heroes.game.GameMode;
import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.progression.PlayerStatsManager;
import me.stolyy.heroes.progression.PlayerStatsManager.Stat;
import me.stolyy.heroes.progression.StatsFormat;
import me.stolyy.heroes.vfx.ui.ChatPanel;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

public class LeaderboardCommand extends HeroesCommand {
    private static final int ENTRIES_PER_PAGE = 10;

    public LeaderboardCommand() {
        super("leaderboard", "View ELO, level and stat leaderboard rankings",
                "/leaderboard [1v1|2v2|level|kills|deaths|wins|games] [hero|1v1|2v2|all] [page]",
                List.of("lb", "elo"));
    }

    @Override
    protected void execute(Player player, String[] args) {
        GameMode mode = null;
        Stat stat = null;
        boolean levelBoard = false;
        String hero = null;
        int page = 1;

        for (String arg : args) {
            Optional<GameMode> parsedMode = GameMode.fromToken(arg).filter(GameMode::hasElo);
            if (parsedMode.isPresent()) {
                mode = parsedMode.get();
                continue;
            }
            Optional<Stat> parsedStat = Stat.fromToken(arg);
            if (parsedStat.isPresent()) {
                stat = parsedStat.get();
                continue;
            }
            String lower = arg.toLowerCase(Locale.ROOT);
            if (lower.equals("all")) {
                mode = null;
            } else if (lower.equals("level") || lower.equals("levels")) {
                levelBoard = true;
            } else if (HeroConfig.exists(HeroConfig.resolve(arg))) {
                // A hero filter only makes sense on the level board — imply it so "/lb karakot" works.
                hero = HeroConfig.resolve(arg);
                levelBoard = true;
            } else {
                try {
                    page = Math.max(1, Integer.parseInt(arg));
                } catch (NumberFormatException e) {
                    sendUsage(player);
                    return;
                }
            }
        }

        boolean statBoard = !levelBoard && stat != null;
        if (!levelBoard && !statBoard && mode == null) mode = GameMode.ONE_V_ONE;

        // One entry past the page tells whether there is a next one.
        List<PlayerStatsManager.LeaderboardEntry> entries = StatsFormat.queryLeaderboard(
                levelBoard, hero, statBoard ? stat : null, mode, page * ENTRIES_PER_PAGE + 1);
        page = Math.min(page, Math.max(1, (int) Math.ceil((double) entries.size() / ENTRIES_PER_PAGE)));
        int startIndex = (page - 1) * ENTRIES_PER_PAGE;
        int endIndex = Math.min(startIndex + ENTRIES_PER_PAGE, entries.size());

        player.sendMessage(ChatPanel.header(
                StatsFormat.leaderboardTitle(levelBoard, hero, statBoard ? stat : null, mode)));
        TextColor valueColor = levelBoard ? ChatPanel.LEVEL : statBoard ? colorOf(stat) : ChatPanel.ELO;
        for (int i = startIndex; i < endIndex; i++) {
            PlayerStatsManager.LeaderboardEntry entry = entries.get(i);
            boolean self = entry.name().equalsIgnoreCase(player.getName());
            player.sendMessage(Component.text(" #" + (i + 1) + " ", rankColor(i + 1))
                    .append(ChatPanel.link(Component.text(entry.name(), self ? NamedTextColor.GREEN : NamedTextColor.WHITE),
                            "/stats " + entry.name()))
                    .append(Component.text("  "))
                    .append(ChatPanel.value(StatsFormat.leaderboardValue(levelBoard, entry.value()), valueColor)));
        }

        String board = levelBoard ? "level" + (hero == null ? "" : " " + HeroConfig.commandName(hero))
                : (statBoard ? stat.token() + " " : "") + (mode == null ? "all" : mode.token());
        List<Component> pages = new ArrayList<>();
        if (page > 1) pages.add(ChatPanel.button("« Back", "/leaderboard " + board + " " + (page - 1)));
        pages.add(Component.text("Page " + page, NamedTextColor.GRAY));
        if (entries.size() > endIndex) pages.add(ChatPanel.button("Next »", "/leaderboard " + board + " " + (page + 1)));
        player.sendMessage(ChatPanel.buttons(pages));
        player.sendMessage(ChatPanel.buttons(
                ChatPanel.button("1v1", "/leaderboard 1v1"), ChatPanel.button("2v2", "/leaderboard 2v2"),
                ChatPanel.button("Level", "/leaderboard level"), ChatPanel.button("Wins", "/leaderboard wins"),
                ChatPanel.button("Kills", "/leaderboard kills"), ChatPanel.button("Games", "/leaderboard games")));
    }

    private static TextColor rankColor(int rank) {
        return switch (rank) {
            case 1 -> NamedTextColor.GOLD;
            case 2 -> NamedTextColor.WHITE;
            case 3 -> NamedTextColor.RED;
            default -> NamedTextColor.GRAY;
        };
    }

    private static TextColor colorOf(Stat stat) {
        return switch (stat) {
            case KILLS -> ChatPanel.KILLS;
            case DEATHS -> ChatPanel.DEATHS;
            case WINS -> ChatPanel.WINS;
            case GAMES -> NamedTextColor.WHITE;
        };
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        if (args.length == 1) {
            Stream<String> prefixes = Stream.concat(GameMode.rankedTokens().stream(), Stream.of("level"));
            prefixes = Stream.concat(prefixes, Stat.tokens().stream());
            return TabComplete.startsWith(Stream.concat(prefixes, leaderboardHeroes()), args[0]);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("level")) {
            return TabComplete.startsWith(leaderboardHeroes(), args[1]);
        }
        if (args.length == 2 && Stat.fromToken(args[0]).isPresent()) {
            return TabComplete.startsWith(Stream.concat(GameMode.rankedTokens().stream(), Stream.of("all")), args[1]);
        }
        return Collections.emptyList();
    }

    // Admin-only heroes stay off the level boards — nobody earns levels on them legitimately.
    private static Stream<String> leaderboardHeroes() {
        return HeroConfig.getAvailableNames().stream()
                .filter(name -> !HeroConfig.isAdminOnly(name)).map(HeroConfig::commandName);
    }
}
