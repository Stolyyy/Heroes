package me.stolyy.heroes.command.general;

import me.stolyy.heroes.command.HeroesCommand;
import me.stolyy.heroes.command.TabComplete;
import me.stolyy.heroes.game.PracticeManager;
import me.stolyy.heroes.hero.HeroConfig;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;

/** /practice toggles the lobby practice range; /practice <hero> tries a hero there, owned or not. */
public class PracticeCommand extends HeroesCommand {

    public PracticeCommand() {
        super("practice", "Enter or leave the practice range, or try a hero there",
                "/practice [hero]", List.of("range", "train"));
    }

    @Override
    protected void execute(Player player, String[] args) {
        if (args.length > 0) {
            String heroName = HeroConfig.resolve(args[0]);
            if (!isPracticeable(player, heroName)) {
                player.sendMessage(Component.text("Hero not found: " + args[0], NamedTextColor.RED));
                return;
            }
            PracticeManager.practiceAs(player, heroName);
        } else if (PracticeManager.isPracticing(player)) {
            PracticeManager.exitPractice(player, true);
        } else {
            PracticeManager.enterPractice(player);
        }
    }

    /** Every hero in the roster, admin-only ones for ops alone. */
    private static boolean isPracticeable(CommandSender sender, String heroName) {
        return HeroConfig.getAvailableNames().contains(heroName)
                && (!HeroConfig.isAdminOnly(heroName) || sender.isOp());
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        if (args.length != 1) return List.of();
        return TabComplete.startsWith(
                HeroConfig.getAvailableNames().stream().filter(name -> isPracticeable(sender, name)).map(HeroConfig::commandName), args[0]);
    }
}
