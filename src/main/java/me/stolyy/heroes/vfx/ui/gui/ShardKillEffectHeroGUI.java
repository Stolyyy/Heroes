package me.stolyy.heroes.vfx.ui.gui;

import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.progression.KillEffectShardKind;
import me.stolyy.heroes.progression.KillEffectShards;
import me.stolyy.heroes.vfx.effect.ItemBuilder;
import me.stolyy.heroes.vfx.killeffect.KillEffects;
import me.stolyy.heroes.vfx.ui.GuiText;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Paginated hero picker for opening a {@link KillEffectShardKind#HERO} Kill Effect Shard. Lists only heroes with at
 * least one effect the player could win ({@link KillEffectShards#eligibleByHero}).
 */
public class ShardKillEffectHeroGUI extends GUI {
    private static final int PAGE_CAP = 45;
    private static final int SLOT_PREV = 45;
    private static final int SLOT_BACK = 49;
    private static final int SLOT_NEXT = 53;

    private final @Nullable GUI returnTo;
    private final Pager pager = new Pager(PAGE_CAP);
    private final Map<Integer, String> slotToHero = new HashMap<>();
    private int totalHeroes;

    public ShardKillEffectHeroGUI(Player player, @Nullable GUI returnTo) {
        super(player, 54, GuiText.raw("gui.shards.kill-effect-hero-title"));
        this.returnTo = returnTo;
    }

    @Override
    protected void populate() {
        inventoryItems.clear();
        slotToHero.clear();

        List<Map.Entry<String, List<KillEffects.KillEffect>>> entries =
                new ArrayList<>(KillEffectShards.eligibleByHero(player).entrySet());
        totalHeroes = entries.size();

        List<Map.Entry<String, List<KillEffects.KillEffect>>> slice = pager.slice(entries);
        for (int i = 0; i < slice.size(); i++) {
            String heroId = slice.get(i).getKey();
            List<KillEffects.KillEffect> effects = slice.get(i).getValue();

            List<Component> lore = new ArrayList<>();
            lore.add(GuiText.component("gui.shards.kill-effect-hero-count-lore", "count", effects.size()));
            for (KillEffects.KillEffect effect : effects) {
                lore.add(GuiText.component("gui.shards.kill-effect-hero-effect-lore", "effect", effect.displayName()));
            }
            lore.add(Component.empty());
            lore.add(GuiText.component("gui.shards.kill-effect-hero-click-lore"));
            inventoryItems.put(i, ItemBuilder.from(Material.SPONGE)
                    .name(GuiText.component("gui.shards.hero-select-item-name", "hero", HeroConfig.formatName(heroId)))
                    .lore(lore)
                    .modelData("gui", "heroes", heroId.toLowerCase(Locale.ROOT))
                    .build());
            slotToHero.put(i, heroId);
        }

        if (pager.hasPrev()) {
            inventoryItems.put(SLOT_PREV, ItemBuilder.from(Material.ARROW)
                    .name(GuiText.component("gui.nav.prev-page"))
                    .build());
        }
        inventoryItems.put(SLOT_BACK, backItem());
        if (pager.hasNext(totalHeroes)) {
            inventoryItems.put(SLOT_NEXT, ItemBuilder.from(Material.ARROW)
                    .name(GuiText.component("gui.nav.next-page"))
                    .build());
        }
    }

    @Override
    public void handleClick(InventoryClickEvent event) {
        if (ShardsGUI.refuseOutsideLobby(player)) return;
        int slot = event.getSlot();
        if (slot == SLOT_BACK) {
            returnToParent();
            return;
        }
        if (slot == SLOT_PREV && pager.prev()) {
            playClick();
            populate();
            update();
            return;
        }
        if (slot == SLOT_NEXT && pager.next(totalHeroes)) {
            playClick();
            populate();
            update();
            return;
        }

        String heroId = slotToHero.get(slot);
        if (heroId == null) return;
        KillEffectShards.ConsumeResult result = KillEffectShards.consumeHero(player, heroId);
        if (!ShardsGUI.reportKillEffect(this, KillEffectShardKind.HERO, result)) returnToParent();
    }

    private void returnToParent() {
        if (returnTo != null) GUIManager.open(player, returnTo);
        else GUIManager.close(player);
    }

    @Override
    protected GUI getParentGUI() {
        return returnTo;
    }
}
