package me.stolyy.heroes.command.admin;

import me.stolyy.heroes.command.HeroesCommand;
import me.stolyy.heroes.command.TabComplete;
import me.stolyy.heroes.util.ResourcePacks;
import me.stolyy.heroes.util.ResourcePacks.Pack;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;

/** /pack shows which resource pack the server sends; /pack reload switches to the newest published one. */
public class PackCommand extends HeroesCommand {

    public PackCommand() {
        super("pack", "Show or update the server resource pack", "/pack [reload]", List.of(), "heroes.pack", false);
    }

    @Override
    protected void execute(CommandSender sender, String[] args) {
        if (!ResourcePacks.isEnabled()) {
            sender.sendMessage(Component.text("The plugin isn't sending a pack: resource-pack.manifest-url is empty in game-config.yml.",
                    NamedTextColor.RED));
        } else if (args.length == 0) {
            sendCurrent(sender);
        } else if (args[0].equalsIgnoreCase("reload")) {
            reload(sender);
        } else {
            sender.sendMessage(Component.text("Usage: " + getUsage(), NamedTextColor.YELLOW));
        }
    }

    private static void sendCurrent(CommandSender sender) {
        Pack pack = ResourcePacks.current();
        if (pack == null) {
            sender.sendMessage(Component.text("No pack loaded yet. Try /pack reload.", NamedTextColor.RED));
            return;
        }
        sender.sendMessage(Component.text("Resource pack " + pack.version(), NamedTextColor.GREEN)
                .append(Component.text(" (click to download)", NamedTextColor.GRAY))
                .clickEvent(ClickEvent.openUrl(pack.url().toString())));
    }

    private static void reload(CommandSender sender) {
        Pack before = ResourcePacks.current();
        sender.sendMessage(Component.text("Checking for a new pack...", NamedTextColor.GRAY));
        ResourcePacks.reload(error -> {
            if (error != null) {
                sender.sendMessage(Component.text("Couldn't read the newest pack: " + error, NamedTextColor.RED));
                return;
            }
            Pack pack = ResourcePacks.current();
            // Whoever runs this is usually checking a model, so they get it even in a game.
            if (sender instanceof Player player) ResourcePacks.sendIfMissing(player);
            sender.sendMessage(pack.equals(before)
                    ? Component.text("Pack " + pack.version() + " is already the newest.", NamedTextColor.YELLOW)
                    : Component.text("Sending pack " + pack.version()
                            + ". Players in a game get it when they're back in the lobby.", NamedTextColor.GREEN));
        });
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        return args.length == 1 ? TabComplete.startsWith(List.of("reload"), args[0]) : List.of();
    }
}
