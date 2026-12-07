package me.stolyy.heroes.vfx.ui.gui;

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

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Paginated kill effect picker for opening a {@link KillEffectShardKind#CHOSEN} Kill Effect Shard. Lists every pool
 * effect the player has not unlocked ({@link KillEffectShards#eligible}) and grants the chosen one.
 */
public class ShardKillEffectSelectGUI extends GUI {
    private static final int PAGE_CAP = 45;
    private static final int SLOT_PREV = 45;
    private static final int SLOT_BACK = 49;
    private static final int SLOT_NEXT = 53;

    private final @Nullable GUI returnTo;
    private final Pager pager = new Pager(PAGE_CAP);
    private final Map<Integer, KillEffects.KillEffect> slotToEffect = new HashMap<>();
    private int totalEffects;

    public ShardKillEffectSelectGUI(Player player, @Nullable GUI returnTo) {
        super(player, 54, GuiText.raw("gui.shards.kill-effect-select-title"));
        this.returnTo = returnTo;
    }

    @Override
    protected void populate() {
        inventoryItems.clear();
        slotToEffect.clear();

        List<KillEffects.KillEffect> pool = KillEffectShards.eligible(player);
        totalEffects = pool.size();

        List<KillEffects.KillEffect> slice = pager.slice(pool);
        for (int i = 0; i < slice.size(); i++) {
            KillEffects.KillEffect effect = slice.get(i);
            List<Component> lore = KillEffectGUI.headerLore(effect);
            lore.add(Component.empty());
            lore.add(GuiText.component("gui.shards.kill-effect-select-click-lore"));
            inventoryItems.put(i, ItemBuilder.from(KillEffectGUI.icon(effect))
                    .name(GuiText.component("gui.shards.kill-effect-select-item-name", "effect", effect.displayName()))
                    .lore(lore)
                    .build());
            slotToEffect.put(i, effect);
        }

        if (pager.hasPrev()) {
            inventoryItems.put(SLOT_PREV, ItemBuilder.from(Material.ARROW)
                    .name(GuiText.component("gui.nav.prev-page"))
                    .build());
        }
        inventoryItems.put(SLOT_BACK, backItem());
        if (pager.hasNext(totalEffects)) {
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
        if (slot == SLOT_NEXT && pager.next(totalEffects)) {
            playClick();
            populate();
            update();
            return;
        }

        KillEffects.KillEffect effect = slotToEffect.get(slot);
        if (effect == null) return;
        KillEffectShards.ConsumeResult result = KillEffectShards.consumeChosen(player, effect.id());
        if (!ShardsGUI.reportKillEffect(this, KillEffectShardKind.CHOSEN, result)) returnToParent();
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
