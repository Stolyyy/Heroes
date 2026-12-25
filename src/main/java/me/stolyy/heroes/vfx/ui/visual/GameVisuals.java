package me.stolyy.heroes.vfx.ui.visual;

import me.stolyy.heroes.ability.kit.bug.BugCharms;
import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.game.Game;
import me.stolyy.heroes.game.GamePlayer;
import me.stolyy.heroes.game.Team;
import me.stolyy.heroes.game.TeamColor;
import me.stolyy.heroes.game.rules.WinCondition;
import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.hero.minion.MinionHero;
import me.stolyy.heroes.vfx.effect.ParticleBuilder;
import me.stolyy.heroes.vfx.effect.SoundBuilder;
import me.stolyy.heroes.vfx.ui.GuiText;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import me.stolyy.heroes.command.general.GameStatsCommand;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.ScoreboardManager;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class GameVisuals {
    // Separator entry above the viewer's own lines; distinct from the "§<ordinal>" team separators.
    private static final String OWN_LINES_SPACER = "§7§r";

    private final Game game;
    // One scoreboard per viewer, so the sidebar can carry that viewer's own hero and kills. Every board
    // holds the same teams and health scores; only the sidebar differs.
    private final Map<UUID, Board> boards = new HashMap<>();
    private final Map<String, Integer> healthScores = new HashMap<>();

    private BukkitTask countdownTask;

    private record Board(Scoreboard scoreboard, Objective sidebar, Objective tabHealth, Objective belowNameHealth) {
        void clearSidebar() {
            for (String entry : scoreboard.getEntries()) {
                sidebar.getScore(entry).resetScore();
            }
        }

        void setSidebar(Map<String, Integer> lines) {
            for (Map.Entry<String, Integer> line : lines.entrySet()) {
                sidebar.getScore(line.getKey()).setScore(line.getValue());
            }
        }
    }

    public GameVisuals(Game game) {
        this.game = game;
    }

    private Board boardFor(Player viewer) {
        Board existing = boards.get(viewer.getUniqueId());
        if (existing != null) return existing;

        ScoreboardManager manager = Bukkit.getScoreboardManager();
        Scoreboard scoreboard = manager.getNewScoreboard();

        Objective sidebar = scoreboard.registerNewObjective(
                "GameInfo", Criteria.DUMMY, GuiText.component("scoreboard.game.title"));
        sidebar.setDisplaySlot(DisplaySlot.SIDEBAR);

        Component healthSymbol = GuiText.component("scoreboard.game.health-symbol");
        Objective tabHealth = scoreboard.registerNewObjective("tabHealth", Criteria.DUMMY, healthSymbol);
        tabHealth.setDisplaySlot(DisplaySlot.PLAYER_LIST);

        Objective belowNameHealth = scoreboard.registerNewObjective("belowNameHealth", Criteria.DUMMY, healthSymbol);
        belowNameHealth.setDisplaySlot(DisplaySlot.BELOW_NAME);

        Board board = new Board(scoreboard, sidebar, tabHealth, belowNameHealth);
        for (Map.Entry<String, Integer> health : healthScores.entrySet()) {
            tabHealth.getScore(health.getKey()).setScore(health.getValue());
            belowNameHealth.getScore(health.getKey()).setScore(health.getValue());
        }
        syncScoreboardTeams(board.scoreboard(), teamMemberships());
        boards.put(viewer.getUniqueId(), board);
        return board;
    }

    public void updateHealthScore(Player player, int health) {
        healthScores.put(player.getName(), health);
        for (Board board : boards.values()) {
            board.tabHealth().getScore(player.getName()).setScore(health);
            board.belowNameHealth().getScore(player.getName()).setScore(health);
        }
    }

    public void reset() {
        cancelTasks();
        for (Board board : boards.values()) {
            board.clearSidebar();
        }
        applyScoreboardToAll();
    }

    // Replaces every sidebar with the same single end-of-game line.
    private void showEndLine(Component text) {
        reset();
        String scoreText = LegacyComponentSerializer.legacySection().serialize(text);
        for (Board board : boards.values()) {
            board.sidebar().getScore(scoreText).setScore(1);
        }
        applyScoreboardToAll();
    }

    public void showCountdown() {
        if (countdownTask != null) countdownTask.cancel();
        final int start = GameConfigManager.getCountdownTime();

        countdownTask = new BukkitRunnable() {
            int time = start;
            @Override
            public void run() {
                if (time == 5) {
                    for (Player p : game.onlinePlayers()) {
                        SoundBuilder.of("announcer.startgame").volume(1).pitch(1).play(p);
                    }
                }
                if (time > 0) {
                    Title title = Titles.of(
                            Component.text(String.valueOf(time), NamedTextColor.YELLOW),
                            Component.empty(),
                            Titles.SHORT);
                    for (Player p : game.onlinePlayers()) {
                        p.showTitle(title);
                    }
                    time--;
                } else {
                    Title title = Titles.of(
                            GuiText.component("scoreboard.game.countdown-go"),
                            GuiText.component("scoreboard.game.countdown-started"),
                            Titles.SHORT);
                    for (Player p : game.onlinePlayers()) {
                        p.showTitle(title);
                    }
                    cancel();
                }
            }
        }.runTaskTimer(Heroes.getInstance(), 0L, 20L);
    }

    public void draw() {
        showEndLine(GameConfigManager.getMessage("end.draw.title"));

        for (Player p : game.onlinePlayers()) {
            for (Component line : GameConfigManager.getMessageList("end.draw.chat", Map.of())) {
                p.sendMessage(line);
            }
        }
    }

    public void win(Team team, Map<String, String> placeholders) {
        showEndLine(GameConfigManager.getMessage("end.victory.title", placeholders));

        for (Player p : game.onlinePlayers()) {
            // Eliminated players sit on SPECTATOR by now — judge them by their original team
            // so a dead player whose teammate clinched the win still sees VICTORY.
            var color = game.originalColor(p.getUniqueId());
            if (color == null) color = game.playerColor(p.getUniqueId());
            if (color == TeamColor.SPECTATOR) {
                // Someone who only ever watched did not lose anything: they are told who won.
                p.showTitle(Titles.of(
                        GameConfigManager.getMessage("end.victory.subtitle", placeholders), Component.empty(), Titles.END));
                for (Component line : GameConfigManager.getMessageList("end.victory.chat", placeholders)) {
                    p.sendMessage(line);
                }
                continue;
            }
            Team playerTeam = game.getTeams().get(color);
            if (playerTeam == team) {
                p.showTitle(Titles.of(
                        GuiText.component("scoreboard.game.victory-title"), Component.empty(), Titles.END));
                // Celebration burst at each winner. Particles rather than a real firework —
                // firework explosions deal vanilla damage and could kill low-HP players.
                ParticleBuilder.of(Particle.FIREWORK)
                        .count(60)
                        .offset(0.5, 1.0, 0.5)
                        .extra(0.1)
                        .spawn(p.getLocation().add(0, 1, 0));
                for (Component line : GameConfigManager.getMessageList("end.victory.chat", placeholders)) {
                    p.sendMessage(line);
                }
            } else {
                p.showTitle(Titles.of(
                        GuiText.component("scoreboard.game.defeat-title"),
                        GameConfigManager.getMessage("end.defeat.subtitle", placeholders), Titles.END));
                p.sendMessage(GameConfigManager.getMessage("end.defeat.title", placeholders));
            }
        }
    }

    /**
     * Chat roster at countdown start: one line per team (or one line of players when every team has a
     * single member), each name in its team colour followed by the hero it plays. Bots are listed
     * like players. Hovering Bug shows the equipped charms. Sent to everyone in the game, spectators included.
     */
    public void sendStartRoster() {
        Map<TeamColor, List<UUID>> rosters = new EnumMap<>(TeamColor.class);
        for (TeamColor color : TeamColor.values()) {
            if (color == TeamColor.SPECTATOR || game.members(color).isEmpty()) continue;
            rosters.put(color, List.copyOf(game.members(color)));
        }
        boolean freeForAll = rosters.values().stream().allMatch(members -> members.size() == 1);

        List<Component> lines = new ArrayList<>();
        if (freeForAll) {
            lines.add(GameConfigManager.getMessage("game.roster.ffa-header"));
            List<Component> names = new ArrayList<>();
            rosters.forEach((color, members) -> names.add(rosterName(color, members.get(0))));
            lines.add(Component.join(JoinConfiguration.separator(GameConfigManager.getMessage("game.roster.separator")), names));
        } else {
            lines.add(GameConfigManager.getMessage("game.roster.header"));
            rosters.forEach((color, members) -> {
                String team = LegacyComponentSerializer.legacyAmpersand()
                        .serialize(Component.text(color.displayName(), color.textColor()));
                Component line = GameConfigManager.getMessage("game.roster.team", Map.of("team", team));
                List<Component> names = members.stream().map(uuid -> rosterName(color, uuid)).toList();
                lines.add(line.append(Component.join(
                        JoinConfiguration.separator(GameConfigManager.getMessage("game.roster.separator")), names)));
            });
        }

        for (Player p : game.onlinePlayers()) {
            for (Component line : lines) p.sendMessage(line);
        }
    }

    private Component rosterName(TeamColor color, UUID uuid) {
        GamePlayer gamePlayer = game.getGamePlayer(uuid);
        Component hero = GameConfigManager.getMessage("game.roster.hero",
                Map.of("hero", HeroConfig.formatName(gamePlayer.currentHeroName())));
        if (gamePlayer.currentHeroName().equalsIgnoreCase("bug")) {
            List<Component> charms = BugCharms.equippedLines(uuid);
            hero = hero.hoverEvent(HoverEvent.showText(charms.isEmpty()
                    ? GameConfigManager.getMessage("game.roster.charms-none")
                    : Component.join(JoinConfiguration.newlines(), charms)));
        }
        return Component.text(game.participantName(gamePlayer), color.textColor()).append(hero);
    }

    /**
     * The viewer's own end-of-game recap: hero and duration, kills/deaths, damage dealt and taken,
     * each with its breakdown on hover. {@code xpByHero} is null when the player earned no XP.
     */
    public void sendPersonalStats(Player p, GamePlayer gamePlayer, Map<String, Integer> xpByHero) {
        long seconds = game.durationMs() / 1000;
        List<Component> headerHover = new ArrayList<>();
        headerHover.add(GameConfigManager.getMessage("end.stats.header-team",
                Map.of("team", game.originalColor(gamePlayer.uuid()).displayName())));
        if (xpByHero != null) {
            for (Map.Entry<String, Integer> xp : xpByHero.entrySet()) {
                headerHover.add(GameConfigManager.getMessage("end.stats.header-xp", Map.of(
                        "hero", HeroConfig.formatName(xp.getKey()), "xp", String.valueOf(xp.getValue()))));
            }
        }
        p.sendMessage(GameConfigManager.getMessage("end.stats.header", Map.of(
                        "hero", HeroConfig.formatName(gamePlayer.currentHeroName()),
                        "duration", String.format("%d:%02d", seconds / 60, seconds % 60)))
                .hoverEvent(HoverEvent.showText(Component.join(JoinConfiguration.newlines(), headerHover))));

        p.sendMessage(GameConfigManager.getMessage("end.stats.kills-deaths", Map.of(
                "kills", String.valueOf(gamePlayer.kills()),
                "deaths", String.valueOf(gamePlayer.deaths()))));

        double dealt = gamePlayer.damageDealt();
        List<Component> dealtHover = new ArrayList<>();
        dealtHover.add(GameConfigManager.getMessage("end.stats.dealt-void",
                Map.of("void_damage", damageText(gamePlayer.voidDamageDealt()))));
        List<Map.Entry<String, Double>> topAbilities = gamePlayer.damageByAbility().entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .limit(3)
                .toList();
        for (int i = 0; i < topAbilities.size(); i++) {
            Map.Entry<String, Double> ability = topAbilities.get(i);
            dealtHover.add(GameConfigManager.getMessage("end.stats.dealt-ability", Map.of(
                    "rank", String.valueOf(i + 1),
                    "ability", ability.getKey(),
                    "damage", damageText(ability.getValue()),
                    "share", String.valueOf(Math.round(100 * ability.getValue() / dealt)))));
        }
        p.sendMessage(GameConfigManager.getMessage("end.stats.damage-dealt", Map.of("damage", damageText(dealt)))
                .hoverEvent(HoverEvent.showText(Component.join(JoinConfiguration.newlines(), dealtHover))));

        p.sendMessage(GameConfigManager.getMessage("end.stats.damage-taken",
                        Map.of("damage", damageText(gamePlayer.damageTaken())))
                .hoverEvent(HoverEvent.showText(GameConfigManager.getMessage("end.stats.taken-void",
                        Map.of("void_damage", damageText(gamePlayer.voidDamageTaken()))))));

        p.sendMessage(GameConfigManager.getMessage("end.stats.full-link")
                .hoverEvent(HoverEvent.showText(GameConfigManager.getMessage("end.stats.full-link-hover")))
                .clickEvent(ClickEvent.runCommand("/" + GameStatsCommand.NAME)));
    }

    private String damageText(double damage) {
        return String.format("%.1f", damage);
    }

    /**
     * One tick of the respawn countdown title, driven by Game.gameTick's pausable counter:
     * seconds > 0 shows "Respawning in N", 0 shows the welcome-back title.
     */
    public void showRespawnTick(Player player, int seconds) {
        if (seconds > 0) {
            player.showTitle(Titles.of(
                    GuiText.component("scoreboard.game.respawn-countdown", "seconds", seconds),
                    Component.empty(), Titles.SHORT));
        } else {
            player.showTitle(Titles.of(
                    GuiText.component("scoreboard.game.respawn-done-title"),
                    GuiText.component("scoreboard.game.respawn-done-subtitle"),
                    Titles.SHORT));
        }
    }

    public void update() {
        Map<TeamColor, Set<String>> memberships = teamMemberships();
        Map<String, Integer> sidebar = new LinkedHashMap<>();

        String timeStr = formatTime(game.secondsLeft());
        Component timeComponent = GuiText.component("scoreboard.game.time-line", "time", timeStr);
        String timeScoreText = LegacyComponentSerializer.legacySection().serialize(timeComponent);
        sidebar.put(timeScoreText, game.settings().timer());

        // Roster count, not onlinePlayers — bot NPCs get sidebar lines too.
        int ownLinesTop = game.rosterSize() + 3;
        // The map sits under the timer for everyone, above the viewer's own lines.
        sidebar.put(LegacyComponentSerializer.legacySection().serialize(GuiText.component(
                "scoreboard.game.map-line", "map", game.settings().map().name())), ownLinesTop + 1);
        int line = game.rosterSize() + 1;

        line = switch (game.gameModePreset()) {
            case TDM -> renderTeamKillLines(sidebar, line);
            case EVOLUTION -> renderEvolutionLines(sidebar, line);
            case DEFAULT, SERIES, NUZLOCKE, IRONMAN, BOSS -> renderLivesLines(sidebar, line);
        };

        List<Player> spectators = game.onlinePlayers().stream()
                .filter(p -> game.playerColor(p.getUniqueId()) == TeamColor.SPECTATOR)
                .toList();

        if (!spectators.isEmpty()) {
            sidebar.put("§f", --line);
            Component spectatorsHeader = GuiText.component("scoreboard.game.spectators-header");
            sidebar.put(LegacyComponentSerializer.legacySection().serialize(spectatorsHeader), --line);

            for (Player p : spectators) {
                Component spectatorComponent = GuiText.component("scoreboard.game.spectator-entry", "player", p.getName());
                String spectatorScoreText = LegacyComponentSerializer.legacySection().serialize(spectatorComponent);
                sidebar.put(spectatorScoreText, --line);
            }
        }

        for (Player viewer : game.onlinePlayers()) {
            Board board = boardFor(viewer);
            syncScoreboardTeams(board.scoreboard(), memberships);
            board.clearSidebar();
            board.setSidebar(sidebar);
            board.setSidebar(ownLines(viewer, ownLinesTop));
        }

        applyScoreboardToAll();
    }

    // The viewer's own hero and kills, between the timer and the roster. Pure spectators have no
    // GamePlayer, and participants have no hero until the match starts, so they get none.
    private Map<String, Integer> ownLines(Player viewer, int top) {
        GamePlayer gamePlayer = game.getGamePlayer(viewer.getUniqueId());
        if (gamePlayer == null || gamePlayer.currentHeroName() == null) return Map.of();
        LegacyComponentSerializer legacy = LegacyComponentSerializer.legacySection();
        Map<String, Integer> lines = new LinkedHashMap<>();
        lines.put(legacy.serialize(GuiText.component("scoreboard.game.own-hero-line",
                "hero", HeroConfig.formatName(gamePlayer.currentHeroName()))), top);
        lines.put(legacy.serialize(GuiText.component("scoreboard.game.own-kills-line",
                "kills", gamePlayer.kills())), top - 1);
        lines.put(OWN_LINES_SPACER, top - 2);
        return lines;
    }

    // Scoreboard teams give nametags and tab-list names their team color (players AND bot
    // NPCs — both are name-keyed entries). Memberships are re-derived from game state on
    // every update() — cheaper than hooking every join/leave/team-change path individually,
    // since update() already runs on all of them.
    private Map<TeamColor, Set<String>> teamMemberships() {
        Map<TeamColor, Set<String>> memberships = new EnumMap<>(TeamColor.class);
        for (TeamColor color : TeamColor.values()) {
            Set<String> current = new HashSet<>();
            for (UUID uuid : game.members(color)) {
                String name = game.liveEntityName(uuid);
                if (name != null) current.add(name);
            }
            // Team-owned minions ride along: the teammate outline colour resolves from team
            // membership client-side, so the minion's NPC (name entry) AND its body display
            // (uuid entry — non-player entities are team-keyed by UUID string) must be members.
            for (MinionHero minion : game.minionsOf(color)) {
                if (minion.getController() != null && minion.getController().getEntity() != null) {
                    current.add(minion.getController().getEntity().getName());
                }
                if (minion.getBodyDisplay() != null) {
                    current.add(minion.getBodyDisplay().getDisplay().getUniqueId().toString());
                }
            }
            memberships.put(color, current);
        }
        return memberships;
    }

    private static void syncScoreboardTeams(Scoreboard scoreboard, Map<TeamColor, Set<String>> memberships) {
        for (TeamColor color : TeamColor.values()) {
            org.bukkit.scoreboard.Team sbTeam = scoreboard.getTeam("hg_" + color.name());
            if (sbTeam == null) {
                sbTeam = scoreboard.registerNewTeam("hg_" + color.name());
                sbTeam.color(color == TeamColor.SPECTATOR ? NamedTextColor.GRAY : color.textColor());
            }
            Set<String> current = memberships.get(color);
            for (String entry : new HashSet<>(sbTeam.getEntries())) {
                if (!current.contains(entry)) sbTeam.removeEntry(entry);
            }
            for (String name : current) {
                if (!sbTeam.hasEntry(name)) sbTeam.addEntry(name);
            }
        }
    }

    // Default sidebar: per-participant lines with remaining lives, grouped by team. Iterates the
    // team ROSTERS (name-resolved like syncScoreboardTeams), not onlinePlayers — bot NPCs are
    // participants with lives and were invisible on the old player-only sidebar.
    private int renderLivesLines(Map<String, Integer> sidebar, int line) {
        for (TeamColor color : TeamColor.values()) {
            if (color == TeamColor.SPECTATOR) continue;

            // Go by life count
            List<UUID> members = game.members(color).stream()
                    .filter(uuid -> game.liveEntityName(uuid) != null)
                    .sorted(Comparator.<UUID>comparingInt(uuid -> game.getGamePlayer(uuid).currentLives()).reversed())
                    .toList();

            if (!members.isEmpty()) {
                sidebar.put("§" + color.ordinal(), --line);
                for (UUID uuid : members) {
                    String livesStr = " ♥" + game.getGamePlayer(uuid).currentLives();
                    String killsStr = " ⚔" + game.getGamePlayer(uuid).kills();
                    Component playerComponent = Component.text(game.liveEntityName(uuid))
                            .color(color.textColor())
                            .append(Component.text(livesStr, NamedTextColor.WHITE))
                            .append(Component.text(killsStr, NamedTextColor.GRAY));
                    String playerScoreText = LegacyComponentSerializer.legacySection().serialize(playerComponent);
                    sidebar.put(playerScoreText, --line);
                }
            }
        }
        return line;
    }

    private int renderTeamKillLines(Map<String, Integer> sidebar, int line) {
        int killLimit = game.modeConfig().killLimit();
        for (TeamColor color : TeamColor.values()) {
            if (color == TeamColor.SPECTATOR) continue;

            // Roster-based: a team of only bots still plays and still scores.
            if (game.members(color).isEmpty()) continue;

            int killsCount = WinCondition.teamKills(game, color);
            String kills = killLimit > 0
                    ? killsCount + "/" + killLimit
                    : String.valueOf(killsCount);
            Component teamLine = Component.text(color.displayName() + " " + kills).color(color.textColor());
            sidebar.put(LegacyComponentSerializer.legacySection().serialize(teamLine), --line);
        }
        return line;
    }

    private int renderEvolutionLines(Map<String, Integer> sidebar, int line) {
        int killLimit = game.modeConfig().killLimit();
        for (TeamColor color : TeamColor.values()) {
            if (color == TeamColor.SPECTATOR) continue;

            // Roster-based like renderLivesLines — bots evolve through hero orders too.
            List<UUID> members = game.members(color).stream()
                    .filter(uuid -> game.liveEntityName(uuid) != null)
                    .toList();
            if (members.isEmpty()) continue;

            sidebar.put("§" + color.ordinal(), --line);
            for (UUID uuid : members) {
                GamePlayer gamePlayer = game.getGamePlayer(uuid);
                String name = game.liveEntityName(uuid);
                List<String> heroOrder = gamePlayer.heroOrder();
                String text;
                if (heroOrder == null || heroOrder.isEmpty()) {
                    text = name;
                } else {
                    int total = killLimit > 0 ? Math.min(killLimit, heroOrder.size()) : heroOrder.size();
                    text = name + " — " + gamePlayer.currentHeroName()
                            + " (" + (gamePlayer.heroIndex() + 1) + "/" + total + ")";
                }
                if (text.length() > 40) text = text.substring(0, 40); // scoreboard line length limit
                Component playerComponent = Component.text(text).color(color.textColor());
                sidebar.put(LegacyComponentSerializer.legacySection().serialize(playerComponent), --line);
            }
        }
        return line;
    }

    public void cancelTasks() {
        if (countdownTask != null) countdownTask.cancel();
    }

    private void applyScoreboardToAll() {
        Component header = GuiText.component("scoreboard.game.tab-header");
        Component footer = Component.text(LocalDate.now().format(DateTimeFormatter.ofPattern("MM/dd/yyyy")), NamedTextColor.GRAY);
        for (Player p : game.onlinePlayers()) {
            p.setScoreboard(boardFor(p).scoreboard());
            p.sendPlayerListHeaderAndFooter(header, footer);
        }
    }

    private String formatTime(int seconds){
        return String.format("%02d:%02d", seconds / 60, seconds % 60);
    }
}