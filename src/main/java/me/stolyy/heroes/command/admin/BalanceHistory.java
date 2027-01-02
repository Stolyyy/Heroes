package me.stolyy.heroes.command.admin;

import me.stolyy.heroes.game.Game;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.util.ConfigDiff;
import me.stolyy.heroes.util.PatchNotesLog;
import me.stolyy.heroes.util.TemplateConfig;
import me.stolyy.heroes.vfx.ui.ChatPanel;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/** {@code /bal changes} (edited, but not in use yet) and {@code /bal log} (who changed what, and when). */
final class BalanceHistory {
    private static final int MAX_LOG_LINES = 25;
    private static final int MAX_VALUE = 40;

    private BalanceHistory() {}

    // --- /bal changes ---

    /**
     * Lists every value that is different in the files from what {@code player}'s game runs with, then whatever else
     * was edited in the files and not loaded.
     */
    static void sendPending(Player player) {
        Map<String, Set<ConfigDiff.Change>> inGame = new LinkedHashMap<>();
        Map<String, Set<ConfigDiff.Change>> elsewhere = new LinkedHashMap<>();
        try {
            List<Hero> running = runningHeroes(player);
            for (Hero hero : running) {
                Hero.Source source = hero.source();
                add(inGame, source.heroName(), ConfigDiff.between(source.config(), HeroConfig.readFile(source.heroName())));
                add(inGame, "templates", ConfigDiff.between(source.templates(), TemplateConfig.readFile()));
            }
            if (running.isEmpty()) add(elsewhere, "templates", ConfigDiff.between(TemplateConfig.loaded(), TemplateConfig.readFile()));
            List<ConfigDiff.Change> defaults = ConfigDiff.between(HeroConfig.getConfig("default"), HeroConfig.readFile("default"));
            add(elsewhere, "default", defaults);
            for (String name : HeroConfig.getAvailableNames()) {
                if (inGame.containsKey(name) || running.stream().anyMatch(hero -> hero.source().heroName().equalsIgnoreCase(name))) continue;
                List<ConfigDiff.Change> changes = new ArrayList<>(ConfigDiff.between(HeroConfig.getConfig(name), HeroConfig.readFile(name)));
                changes.removeAll(defaults); // what every hero takes over from default.yml is listed once
                add(elsewhere, name, changes);
            }
        } catch (IllegalStateException e) {
            player.sendMessage(Component.text(e.getMessage(), NamedTextColor.RED));
            return;
        }

        player.sendMessage(ChatPanel.header("Balance changes"));
        if (inGame.isEmpty() && elsewhere.isEmpty()) {
            player.sendMessage(Component.text(" Everything in the files is in use.", NamedTextColor.GRAY));
            return;
        }
        send(player, "Not in your game yet", inGame);
        send(player, "Edited in the files, not loaded yet", elsewhere);
        player.sendMessage(ChatPanel.buttons(ChatPanel.button("Reload", "/bal reload"), ChatPanel.button("Log", "/bal log")));
    }

    /** The heroes of everyone in {@code player}'s game; outside a game, the one they practice with. */
    private static List<Hero> runningHeroes(Player player) {
        Game game = GameManager.getPlayerGame(player);
        if (game == null) return Stream.ofNullable(HeroManager.getHero(player)).toList();
        return game.getGamePlayers().keySet().stream().map(HeroManager::getHero).filter(java.util.Objects::nonNull).toList();
    }

    private static void add(Map<String, Set<ConfigDiff.Change>> to, String target, List<ConfigDiff.Change> changes) {
        if (!changes.isEmpty()) to.computeIfAbsent(target, t -> new LinkedHashSet<>()).addAll(changes);
    }

    private static void send(Player player, String title, Map<String, Set<ConfigDiff.Change>> byTarget) {
        if (byTarget.isEmpty()) return;
        player.sendMessage(Component.text(" " + title, NamedTextColor.YELLOW));
        byTarget.forEach((target, changes) -> {
            for (ConfigDiff.Change change : changes) player.sendMessage(line(target, change.path(), change.before(), change.now()));
        });
    }

    private static Component line(String target, String path, @Nullable String before, @Nullable String now) {
        return Component.text("  " + HeroConfig.commandName(target) + " ", NamedTextColor.AQUA)
                .append(Component.text(path + ": ", NamedTextColor.GRAY))
                .append(Component.text(shorten(before, "(new)"), NamedTextColor.GRAY))
                .append(Component.text(" -> ", NamedTextColor.DARK_GRAY))
                .append(Component.text(shorten(now, "(removed)"), NamedTextColor.WHITE));
    }

    private static String shorten(@Nullable String value, String missing) {
        if (value == null) return missing;
        return value.length() <= MAX_VALUE ? value : value.substring(0, MAX_VALUE - 1) + "…";
    }

    // --- /bal log ---

    /** The newest {@code /bal} edits: all of them, those to one hero, or those by one player. */
    static void sendLog(Player player, @Nullable String heroOrEditor) {
        List<PatchNotesLog.Entry> entries = PatchNotesLog.entries();
        String title = "Balance log";
        if (heroOrEditor != null) {
            String target = HeroConfig.resolve(heroOrEditor);
            boolean isTarget = HeroConfig.exists(target) || heroOrEditor.equalsIgnoreCase("default") || heroOrEditor.equalsIgnoreCase("templates");
            entries = entries.stream().filter(entry -> isTarget
                    ? entry.target().equalsIgnoreCase(target)
                    : entry.editors().stream().anyMatch(heroOrEditor::equalsIgnoreCase)).toList();
            title += isTarget ? " of " + heroOrEditor : " by " + heroOrEditor;
        }
        player.sendMessage(ChatPanel.header(title));
        if (entries.isEmpty()) {
            player.sendMessage(Component.text(" No changes.", NamedTextColor.GRAY));
            return;
        }
        String day = null;
        for (PatchNotesLog.Entry entry : entries.subList(0, Math.min(MAX_LOG_LINES, entries.size()))) {
            if (!entry.date().equals(day)) {
                day = entry.date();
                player.sendMessage(Component.text(" " + day, NamedTextColor.YELLOW));
            }
            Component line = line(entry.target(), entry.path(), entry.before(), entry.now());
            player.sendMessage(entry.editors().isEmpty() ? line
                    : line.append(Component.text(" by " + String.join(", ", entry.editors()), NamedTextColor.DARK_GRAY)));
        }
        if (entries.size() > MAX_LOG_LINES) {
            player.sendMessage(Component.text(" " + (entries.size() - MAX_LOG_LINES) + " older ones are in patch-notes.yml.", NamedTextColor.GRAY));
        }
    }

    static List<String> logFilters() {
        return Stream.concat(PatchNotesLog.entries().stream().map(entry -> HeroConfig.commandName(entry.target())),
                PatchNotesLog.entries().stream().flatMap(entry -> entry.editors().stream())).distinct().sorted().toList();
    }
}
