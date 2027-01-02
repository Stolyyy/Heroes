package me.stolyy.heroes.command.admin;

import me.stolyy.heroes.command.HeroesCommand;
import me.stolyy.heroes.command.TabComplete;
import me.stolyy.heroes.game.Game;
import me.stolyy.heroes.game.GameManager;
import me.stolyy.heroes.game.GameState;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.util.GuideConfig;
import me.stolyy.heroes.util.TemplateConfig;
import me.stolyy.heroes.vfx.ui.ChatPanel;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class BalanceCommand extends HeroesCommand {

    public BalanceCommand() {
        super("balance", "Admin command for balancing hero stats",
                "/balance <hero|default|templates|list|changes|log|reload> [path...] [value]",
                List.of("bal", "herobalance"), "heroes.balance", true);
    }

    @Override
    protected void execute(Player player, String[] args) {
        if (args.length == 0) {
            sendUsage(player);
            sendHeroes(player);
            return;
        }

        if (args[0].equalsIgnoreCase("list")) {
            sendHeroes(player);
            return;
        }

        if (args[0].equalsIgnoreCase("changes")) {
            BalanceHistory.sendPending(player);
            return;
        }

        if (args[0].equalsIgnoreCase("log")) {
            BalanceHistory.sendLog(player, args.length > 1 ? args[1] : null);
            return;
        }

        String heroName = HeroConfig.resolve(args[0]);
        if (heroName.equals("reload")) {
            TemplateConfig.reload();
            HeroConfig.load();
            GuideConfig.load();
            player.sendMessage(Component.text("Hero, template and guide configurations reloaded.", NamedTextColor.GREEN));
            PracticeManager.rebuildHero(player);
            reloadGame(player);
            return;
        }

        if (heroName.equals("templates")) {
            boolean changed = TemplateConfig.handleConfigCommand(player, Arrays.copyOfRange(args, 1, args.length));
            if (changed) PracticeManager.rebuildHero(player);
            return;
        }

        if (!heroName.equals("default") && !HeroConfig.exists(heroName)) {
            player.sendMessage(Component.text("Hero not found: " + heroName, NamedTextColor.RED));
            return;
        }

        boolean changed = HeroConfig.handleConfigCommand(player, heroName, Arrays.copyOfRange(args, 1, args.length));
        if (changed && (heroName.equals("default") || heroName.equals(PracticeManager.practiceHeroOf(player)))) {
            PracticeManager.rebuildHero(player);
        }
    }

    /** Gives everyone in {@code player}'s own game a hero built from the new values. Other games keep the ones they have. */
    private static void reloadGame(Player player) {
        Game game = GameManager.getPlayerGame(player);
        if (game == null || game.gameState() == GameState.WAITING) return;
        if (game.gameState() != GameState.IN_PROGRESS) {
            player.sendMessage(Component.text("Your game isn't running right now, so it keeps its heroes. Reload again once it is.", NamedTextColor.YELLOW));
            return;
        }
        try {
            game.reloadHeroes();
        } catch (IllegalStateException e) {
            player.sendMessage(Component.text("Your game keeps its heroes, because one can't be built: " + e.getMessage(), NamedTextColor.RED));
            return;
        }
        Component notice = Component.text(player.getName() + " reloaded the heroes in this game.", NamedTextColor.YELLOW);
        game.onlinePlayers().forEach(member -> member.sendMessage(notice));
    }

    /** Every hero as a link to its values, with the files that aren't heroes as buttons. */
    private static void sendHeroes(Player player) {
        player.sendMessage(ChatPanel.header("Balance"));
        player.sendMessage(ChatPanel.row("Heroes", HeroConfig.getAvailableNames().stream().map(HeroConfig::commandName).sorted()
                .map(name -> ChatPanel.link(Component.text(name, NamedTextColor.WHITE), "/bal " + name)).toList()));
        player.sendMessage(ChatPanel.buttons(
                ChatPanel.button("Default", "/bal default"),
                ChatPanel.button("Templates", "/bal templates"),
                ChatPanel.button("Changes", "/bal changes"),
                ChatPanel.button("Log", "/bal log"),
                ChatPanel.button("Reload", "/bal reload")));
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        if (args.length == 1) {
            List<String> options = new ArrayList<>(HeroConfig.getAvailableNames().stream().map(HeroConfig::commandName).toList());
            options.add("list");
            options.add("changes");
            options.add("log");
            options.add("reload");
            options.add("default");
            options.add("templates");
            return TabComplete.startsWith(options, args[0]);
        }

        if (args[0].equalsIgnoreCase("log")) {
            return args.length == 2 ? TabComplete.startsWith(BalanceHistory.logFilters(), args[1]) : Collections.emptyList();
        }
        if (args[0].equalsIgnoreCase("changes")) return Collections.emptyList();

        String heroName = HeroConfig.resolve(args[0]);
        if (heroName.equals("list") || heroName.equals("reload")) {
            return Collections.emptyList();
        }

        String path = args.length == 2
                ? ""
                : String.join(".", Arrays.copyOfRange(args, 1, args.length - 1));
        if (heroName.equals("templates")) {
            return TabComplete.startsWith(TemplateConfig.getConfigKeys(path), args[args.length - 1]);
        }

        if (!HeroConfig.exists(heroName)) {
            return Collections.emptyList();
        }
        String[] typed = path.isEmpty() ? new String[0] : path.split("\\.");
        String fullPath = String.join(".", HeroConfig.expandShorthand(heroName, typed));
        List<String> options = new ArrayList<>(HeroConfig.getConfigKeys(heroName, fullPath));
        if (typed.length == 0) {
            for (String slot : HeroConfig.ABILITY_SHORTHANDS) {
                if (!options.contains(slot)) options.add(slot);
            }
        }
        return TabComplete.startsWith(options, args[args.length - 1]);
    }
}
