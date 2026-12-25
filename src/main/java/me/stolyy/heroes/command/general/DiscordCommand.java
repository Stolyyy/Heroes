package me.stolyy.heroes.command.general;

import me.stolyy.heroes.command.HeroesCommand;
import me.stolyy.heroes.util.Configs;
import me.stolyy.heroes.util.GameConfigManager;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.command.CommandSender;

import java.util.List;
import java.util.Map;

/** {@code /discord}: sends the Discord invite from {@code discord.invite} as a clickable link. */
public class DiscordCommand extends HeroesCommand {

    public DiscordCommand() {
        super("discord", "Get the invite to the Discord server", "/discord", List.of(), null, false);
    }

    @Override
    protected void execute(CommandSender sender, String[] args) {
        String invite = Configs.requireString(GameConfigManager.getGameConfig(), "discord.invite");
        if (invite.isBlank()) {
            sender.sendMessage(GameConfigManager.getMessage("discord.invite-unset"));
            return;
        }
        sender.sendMessage(GameConfigManager.getMessage("discord.invite", Map.of("link", invite))
                .clickEvent(ClickEvent.openUrl(invite))
                .hoverEvent(HoverEvent.showText(GameConfigManager.getMessage("discord.invite-hover"))));
    }
}
