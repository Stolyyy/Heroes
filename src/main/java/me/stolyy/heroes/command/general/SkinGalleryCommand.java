package me.stolyy.heroes.command.general;

import me.stolyy.heroes.command.HeroesCommand;
import me.stolyy.heroes.command.TabComplete;
import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.ui.gui.GUIManager;
import me.stolyy.heroes.vfx.ui.gui.SkinGalleryGUI;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * {@code /skingallery [hero]} - browse every skin, or one hero's, and right-click one to preview it
 * (card + skin, as a Legendary pull).
 */
public class SkinGalleryCommand extends HeroesCommand {
    public SkinGalleryCommand() {
        super("skingallery", "Browse and preview every skin", "/skingallery [hero]", List.of("gallery", "skins"), null, false);
    }

    @Override
    protected void execute(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            var all = SkinGalleryGUI.everySkin();
            long legendary = all.stream().filter(e -> e.skin().getRarity() == me.stolyy.heroes.vfx.cosmetic.HeroSkin.Rarity.LEGENDARY).count();
            sender.sendMessage(Component.text("Skin gallery: " + all.size() + " skins, " + legendary + " legendary", NamedTextColor.YELLOW));
            return;
        }
        if (args.length == 0) {
            GUIManager.open(player, new SkinGalleryGUI(player, null));
            return;
        }

        String heroId = HeroConfig.resolve(args[0]);
        if (!HeroConfig.exists(heroId) || HeroConfig.isAdminOnly(heroId)) {
            player.sendMessage(GameConfigManager.getMessage("skin.unknown-hero", Map.of("hero", args[0])));
            return;
        }
        if (SkinGalleryGUI.skinsOf(heroId).isEmpty()) {
            player.sendMessage(GameConfigManager.getMessage("skin.no-gallery-skins",
                    Map.of("hero", HeroConfig.formatName(heroId))));
            return;
        }
        GUIManager.open(player, new SkinGalleryGUI(player, null, heroId));
    }

    @Override
    protected List<String> complete(CommandSender sender, String[] args) {
        if (args.length != 1) return Collections.emptyList();
        List<String> options = new ArrayList<>(SkinGalleryGUI.galleryHeroes());
        for (Map.Entry<String, String> alias : HeroConfig.aliases().entrySet()) {
            if (options.contains(alias.getValue())) options.add(alias.getKey());
        }
        return TabComplete.startsWith(options, args[0]);
    }
}
