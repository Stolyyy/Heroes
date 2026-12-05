package me.stolyy.heroes.command.general;

import me.stolyy.heroes.command.HeroesCommand;
import me.stolyy.heroes.vfx.ui.gui.GUIManager;
import me.stolyy.heroes.vfx.ui.gui.SkinGalleryGUI;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Collections;
import java.util.List;

/** {@code /skingallery} - browse every skin and right-click one to preview it (card + skin, as a Legendary pull). */
public class SkinGalleryCommand extends HeroesCommand {
    public SkinGalleryCommand() {
        super("skingallery", "Browse and preview every skin", "/skingallery", List.of("gallery", "skins"), null, false);
    }

    @Override
    protected void execute(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            var all = SkinGalleryGUI.everySkin();
            long legendary = all.stream().filter(e -> e.skin().getRarity() == me.stolyy.heroes.vfx.cosmetic.HeroSkin.Rarity.LEGENDARY).count();
            sender.sendMessage(Component.text("Skin gallery: " + all.size() + " skins, " + legendary + " legendary", NamedTextColor.YELLOW));
            return;
        }
        GUIManager.open(player, new SkinGalleryGUI(player, null));
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        return Collections.emptyList();
    }
}