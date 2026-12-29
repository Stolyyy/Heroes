package me.stolyy.heroes.game;

import me.stolyy.heroes.Heroes;
import me.stolyy.heroes.ability.Ability;
import me.stolyy.heroes.ability.Cooldown;
import me.stolyy.heroes.ability.template.BaseAbility;
import me.stolyy.heroes.control.BotController;
import me.stolyy.heroes.control.Controller;
import me.stolyy.heroes.control.PlayerController;
import me.stolyy.heroes.hero.Hero;
import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.hero.HeroManager;
import me.stolyy.heroes.hero.mechanics.LobbyMobility;
import me.stolyy.heroes.hero.mechanics.StatusEffects;
import me.stolyy.heroes.hero.minion.MinionHero;
import me.stolyy.heroes.hero.minion.MinionManager;
import me.stolyy.heroes.npc.NpcHandle;
import me.stolyy.heroes.npc.NpcServiceProvider;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.progression.PlayerStatsManager;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.effect.DisplayTags;
import me.stolyy.heroes.vfx.effect.TextDisplayBuilder;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Lobby practice range: /practice gives you your selected hero inside the
 * configured practice-arenas (game-config.yml) with full ability use — no game needed.
 * Target dummies spawn at configured points via the NPC layer; they take damage and
 * knockback (they have no Hero — Interactions.applyKnockback special-cases them with
 * DUMMY_WEIGHT) and respawn a few seconds after dying.
 *
 * <p>Walking into an arena starts practice on the spot (a player setting, on by default).
 * Leaving every arena on foot, /practice again, or logging out ends practice mode.
 */
public class PracticeManager {
    private static final String DUMMY_ID_PREFIX = "dummy_";
    private static final int DUMMY_RESPAWN_TICKS = 60;
    private static final double DUMMY_HEALTH = 100.0;
    // Dummies have no Hero and therefore no stat block; Interactions.applyKnockback uses this as
    // their weight so they eat knockback like a mid-roster hero (pug 2.5, karakot 2.0, shoop 3.0).
    public static final double DUMMY_WEIGHT = 2.0;

    private static final Map<UUID, PracticeArena> practicing = new HashMap<>();
    /** The hero id each practicing player is on, which can differ from the one they selected. */
    private static final Map<UUID, String> practiceHeroes = new HashMap<>();
    /** Per online player, whether they stood inside an arena last tick: practice starts on the step in, not while standing. */
    private static final Map<UUID, Boolean> insideArena = new HashMap<>();
    private static final Set<UUID> dummyIds = new HashSet<>();
    private static final List<DummySlot> dummies = new ArrayList<>();

    // --- Lifecycle (wired from Heroes) ---

    public static void initialize() {
        Bukkit.getPluginManager().registerEvents(new QuitListener(), Heroes.getInstance());
        Bukkit.getScheduler().runTaskTimer(Heroes.getInstance(), PracticeManager::tick, 1L, 1L);
    }

    /** Spawns every arena's configured target dummies. Called after worlds are loaded. */
    public static void spawnDummies() {
        DisplayTags.sweep(DisplayTags.PRACTICE_DUMMY_HP);
        for (PracticeArena arena : GameConfigManager.getPracticeArenas()) {
            for (Location loc : arena.dummyLocations()) {
                DummySlot slot = new DummySlot(arena, loc);
                dummies.add(slot);
                slot.spawn();
            }
        }
    }

    public static void clear() {
        for (DummySlot slot : dummies) {
            slot.despawn();
        }
        dummies.clear();
        dummyIds.clear();
        practicing.clear();
        practiceHeroes.clear();
        insideArena.clear();
        DisplayTags.sweep(DisplayTags.PRACTICE_DUMMY_HP);
        StatusEffects.clearAllNonHero();
    }

    /** Removes any loaded dummy HP label not currently owned by an active DummySlot. */
    private static void sweepOrphanHpLabels(World world) {
        if (world == null) return;
        Set<UUID> liveLabels = new HashSet<>();
        for (DummySlot slot : dummies) {
            if (slot.hpLabel != null) {
                liveLabels.add(slot.hpLabel.getUniqueId());
            }
        }
        for (Entity entity : new ArrayList<>(world.getEntitiesByClass(TextDisplay.class))) {
            if (entity.getPersistentDataContainer().has(DisplayTags.PRACTICE_DUMMY_HP, PersistentDataType.BYTE)
                    && !liveLabels.contains(entity.getUniqueId())) {
                entity.remove();
            }
        }
    }

    // --- Player state ---

    public static boolean isPracticing(Player player) {
        return practicing.containsKey(player.getUniqueId());
    }

    /** The arena a practicing player is currently standing in; null when they are not practicing. */
    public static PracticeArena arenaOf(Player player) {
        return practicing.get(player.getUniqueId());
    }

    /** The arena owning {@code hero} (unwrapping minions to their owner), or null when not practicing. */
    public static PracticeArena practiceArenaOf(Hero hero) {
        if (hero instanceof MinionHero minion) {
            hero = minion.getOwner();
        }
        if (hero.getController() instanceof PlayerController pc) {
            return arenaOf(pc.getPlayer());
        }
        return null;
    }

    /** True when {@code hero} is not in practice mode or {@code loc} stays inside its practice arena. */
    public static boolean isWithinPracticeBounds(Hero hero, Location loc) {
        PracticeArena arena = practiceArenaOf(hero);
        return arena == null || arena.contains(loc);
    }

    /** Clamps {@code range} along {@code direction} from {@code start} to the arena boundary (0 if outside). */
    public static double clampPracticeRange(Hero hero, Location start, Vector direction, double range) {
        PracticeArena arena = practiceArenaOf(hero);
        if (arena == null) return range;
        if (!arena.contains(start) || direction.lengthSquared() < 1.0E-9) return 0.0;
        return arena.clampRange(start, direction.clone().normalize(), range);
    }

    private static UUID practiceOwnerId(LivingEntity entity) {
        if (HeroManager.getHero(entity) instanceof MinionHero minion) {
            return minion.getOwnerId();
        }
        return entity.getUniqueId();
    }

    /** True for the NPC id of a target dummy. They aren't registered with {@code NpcManager}, and clicking one does nothing. */
    public static boolean isDummyId(String npcId) {
        return npcId.startsWith(DUMMY_ID_PREFIX);
    }

    /** Practice combat gate: a practicing player (or their summoned minion) hitting a target dummy (no game involved). */
    public static boolean isPracticeHit(LivingEntity attacker, LivingEntity victim) {
        return practicing.containsKey(practiceOwnerId(attacker))
                && dummyIds.contains(victim.getUniqueId());
    }

    /** Live target dummies in {@code entity}'s practice arena (unwrapping summoned minions). */
    public static List<LivingEntity> enemiesFor(LivingEntity entity) {
        PracticeArena arena = practicing.get(practiceOwnerId(entity));
        if (arena == null) {
            throw new IllegalStateException("Entity " + entity.getName() + " (" + entity.getUniqueId()
                    + ") is neither in a game nor practicing");
        }
        List<LivingEntity> result = new ArrayList<>();
        for (DummySlot slot : dummies) {
            if (!slot.arena.name().equals(arena.name())) continue;
            LivingEntity dummy = slot.liveEntity();
            if (dummy != null) result.add(dummy);
        }
        return result;
    }

    /** True if this entity is a practice dummy. Dummies live outside any Game by design. */
    public static boolean isDummy(LivingEntity entity) {
        return dummyIds.contains(entity.getUniqueId());
    }

    /** The arena whose spawn is closest to the player; the first arena when none shares their world. */
    public static PracticeArena nearestArena(Player player) {
        List<PracticeArena> arenas = GameConfigManager.getPracticeArenas();
        PracticeArena best = arenas.get(0);
        double bestDistance = Double.MAX_VALUE;
        for (PracticeArena arena : arenas) {
            Location spawn = arena.spawn();
            if (!spawn.getWorld().equals(player.getWorld())) continue;
            double distance = spawn.distanceSquared(player.getLocation());
            if (distance < bestDistance) {
                bestDistance = distance;
                best = arena;
            }
        }
        return best;
    }

    /** Practice with the hero {@code player} has selected. */
    public static void enterPractice(Player player) {
        String heroName = HeroManager.getHeroName(player);
        if (heroName == null || !HeroConfig.exists(heroName)) {
            player.sendMessage(Component.text("Select a hero first!", NamedTextColor.RED));
            return;
        }
        practiceAs(player, heroName);
    }

    /**
     * Practice with {@code heroName}, owned or not, without changing the player's selected hero. Someone already
     * practicing swaps to it where they stand.
     */
    public static void practiceAs(Player player, String heroName) {
        if (GameManager.isPlayerInGame(player)) {
            player.sendMessage(Component.text("Leave your game before entering practice.", NamedTextColor.RED));
            return;
        }
        if (isPracticing(player)) {
            swapHero(player, heroName);
            return;
        }
        PracticeArena arena = nearestArena(player);
        player.teleport(arena.spawn());
        startPractice(player, arena, heroName);
        player.sendMessage(Component.text("Practicing as " + HeroConfig.formatName(heroName)
                + ". Abilities are live. /practice to leave.", NamedTextColor.GREEN));
    }

    /** Replaces a practicing player's hero with a fresh {@code heroName} on the spot, built from the current YML. */
    public static void swapHero(Player player, String heroName) {
        PracticeArena arena = arenaOf(player);
        tearDownHero(player);
        startPractice(player, arena, heroName);
        player.sendMessage(Component.text("Practicing as " + HeroConfig.formatName(heroName) + ".", NamedTextColor.GREEN));
    }

    /** Rebuilds a practicing player's current hero after a config change; does nothing for anyone else. */
    public static void rebuildHero(Player player) {
        if (isPracticing(player)) swapHero(player, practiceHeroes.get(player.getUniqueId()));
    }

    /** The hero id {@code player} is practicing with; null when they are not practicing. */
    public static @Nullable String practiceHeroOf(Player player) {
        return practiceHeroes.get(player.getUniqueId());
    }

    /** Hands {@code player} a live {@code heroName} where they stand, momentum kept. */
    private static void startPractice(Player player, PracticeArena arena, String heroName) {
        LobbyMobility.reset(player);
        Hero hero = HeroManager.createHero(heroName, new PlayerController(player));
        // Games do this at countdown end; without it practice players kept vanilla's 3.0 entity
        // interaction range while in-game players run at jab_range (5.5), so practice exercised a
        // structurally different reach and hit path from the thing it is meant to rehearse.
        hero.resetStats(hero.getController());
        Ability smash = hero.getSmashAbility();
        if (smash != null) {
            smash.getAllCooldowns().forEach(Cooldown::forceReady);
            if (smash instanceof BaseAbility base && base.getAmmo() != null) {
                base.getAmmo().refill();
            }
        }
        CosmeticManager.apply(hero.getController(), hero);
        // Hero construction raised MAX_HEALTH (e.g. to 100) but left current health at the old
        // 20 — the scaled bar sat at ~20% until first heal. Games fix this via applyEffects;
        // practice has no settings to apply, so top up directly.
        AttributeInstance practiceMaxHealth = player.getAttribute(Attribute.MAX_HEALTH);
        if (practiceMaxHealth != null) player.setHealth(practiceMaxHealth.getValue());
        player.setGameMode(org.bukkit.GameMode.ADVENTURE);
        // Prime the double jump — games do this at countdown end and on every respawn;
        // without it the toggle-flight jump is dead until the first landing.
        player.setAllowFlight(true);

        practicing.put(player.getUniqueId(), arena);
        practiceHeroes.put(player.getUniqueId(), heroName);
    }

    /** Removes the practice hero with everything it left in the world, and the attributes and items it gave. */
    private static void tearDownHero(Player player) {
        practiceHeroes.remove(player.getUniqueId());
        Hero hero = HeroManager.getHero(player);
        if (hero != null) MinionManager.despawnAll(hero);
        HeroManager.removePlayer(player);
        GameEffects.removeEffects(player);
        player.getInventory().clear();
    }

    public static void exitPractice(Player player, boolean toLobby) {
        if (practicing.remove(player.getUniqueId()) == null) return;

        // The walked-out exit never routes through teleportToLobby (which owns the usual
        // inventory reset), so strip the kit items here in every case.
        tearDownHero(player);
        // Practice primed the toggle-flight double jump with setAllowFlight(true). The hero is
        // gone by now, so MovementListener.onDoubleJump no longer cancels PlayerToggleFlightEvent
        // and the leftover mayfly bit is literal creative flight in the lobby. setFlying(false)
        // first: CraftPlayer only rejects setFlying(TRUE) without permission, so this never
        // throws, and it drops anyone already airborne before the permission goes away.
        player.setFlying(false);
        player.setAllowFlight(false);
        player.sendMessage(Component.text("Left practice mode.", NamedTextColor.YELLOW));
        if (toLobby) {
            Heroes.teleportToLobby(player);
        } else {
            LobbyMobility.apply(player);
        }
    }

    // --- Ticking ---

    /** Starts practice for lobby players who step into an arena, unless they turned that off in their settings. */
    private static void tickWalkIns() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!Interactions.isRealPlayer(player)) continue;
            PracticeArena arena = GameConfigManager.arenaAt(player.getLocation());
            Boolean wasInside = insideArena.put(player.getUniqueId(), arena != null);
            boolean steppedIn = arena != null && Boolean.FALSE.equals(wasInside);
            if (!steppedIn || !LobbyMobility.isInLobby(player)) continue;
            if (!PlayerStatsManager.getStats(player).isWalkInPracticeEnabled()) continue;
            String heroName = HeroManager.getHeroName(player);
            if (heroName == null || !HeroConfig.exists(heroName)) continue;
            startPractice(player, arena, heroName);
            player.sendMessage(Component.text("Practicing as " + HeroConfig.formatName(heroName)
                    + ". Walk out to stop.", NamedTextColor.GREEN));
        }
    }

    private static void tick() {
        tickWalkIns();
        for (UUID uuid : new HashSet<>(practicing.keySet())) {
            Player p = Bukkit.getPlayer(uuid);
            Hero hero = HeroManager.getHero(uuid);
            if (p == null || hero == null) {
                if (p != null) {
                    p.setFlying(false);
                    p.setAllowFlight(false);
                }
                if (hero != null) {
                    MinionManager.despawnAll(hero);
                    HeroManager.removeHero(uuid);
                }
                practicing.remove(uuid);
                practiceHeroes.remove(uuid);
                continue;
            }
            // The arena boundary is enforced here rather than only from PlayerMoveEvent:
            // PlayerTeleportEvent carries its own HandlerList, so a blink that lands outside the
            // box (Karakot Teleport, VoidTeleboom, RayOfDoom, CryomancerTimeWarp) was invisible to
            // the move-based check until the player's next step. One authority, every tick,
            // whatever moved them. Safe to mutate `practicing` here — the loop walks a snapshot.
            PracticeArena arena = GameConfigManager.arenaAt(p.getLocation());
            if (arena == null) {
                exitPractice(p, false); // walked/blinked out of every arena — strip practice state, no teleport
                continue;
            }
            practicing.put(uuid, arena);
            hero.tick();
            for (MinionHero minion : new ArrayList<>(MinionManager.getMinions(hero))) {
                Controller mc = minion.getController();
                if (mc == null) {
                    throw new IllegalStateException("Active practice minion " + minion.getName() + " has no controller");
                }
                if (!arena.contains(mc.getLocation())) {
                    mc.teleport(p.getLocation());
                }
                minion.tick();
                if (mc instanceof BotController bot) {
                    bot.tickAI(minion);
                }
            }
        }
        for (DummySlot slot : dummies) {
            slot.tick();
        }
        StatusEffects.tickNonHeroEffects();
    }

    // --- Lifecycle triggers ---

    public static class QuitListener implements Listener {
        @EventHandler
        public void onQuit(PlayerQuitEvent event) {
            Player player = event.getPlayer();
            boolean wasPracticing = practicing.remove(player.getUniqueId()) != null;
            practiceHeroes.remove(player.getUniqueId());
            insideArena.remove(player.getUniqueId());
            // Hero teardown happens in PlayerLeaveListener via GameManager.detach ->
            // HeroManager.removePlayer is a no-op there for practice players, so do it here.
            Hero hero = HeroManager.getHero(player);
            if (hero != null) MinionManager.despawnAll(hero);
            HeroManager.removePlayer(player);
            if (wasPracticing) {
                // resetStats() inside HeroManager.removePlayer re-applied hero attributes/flight,
                // so restore vanilla defaults before PlayerList#save persists player.dat.
                GameEffects.removeEffects(player);
                LobbyMobility.reset(player);
            }
        }
    }

    /** One configured dummy point: keeps a target NPC alive inside its arena, respawning after death or knock-out. */
    private static class DummySlot {
        private static final double HP_LABEL_Y_OFFSET = 0.35;

        private final PracticeArena arena;
        private final Location location;
        private NpcHandle handle;
        private TextDisplay hpLabel;
        private int lastShownHp = -1;
        private int respawnCountdown = -1;

        DummySlot(PracticeArena arena, Location location) {
            this.arena = arena;
            this.location = location;
        }

        LivingEntity liveEntity() {
            if (handle == null) return null;
            LivingEntity entity = NpcServiceProvider.get().getBukkitEntity(handle);
            return (entity != null && entity.isValid() && !entity.isDead()) ? entity : null;
        }

        private boolean isSpawnChunkTicking() {
            World world = location.getWorld();
            return world != null
                    && location.isChunkLoaded()
                    && location.getChunk().getLoadLevel() == Chunk.LoadLevel.ENTITY_TICKING;
        }

        void spawn() {
            if (!isSpawnChunkTicking()) return;
            despawn();
            handle = NpcServiceProvider.get().create(
                    DUMMY_ID_PREFIX + UUID.randomUUID().toString().substring(0, 8), location);
            if (handle == null) return; // NPC backend unavailable
            NpcServiceProvider.get().setProtected(handle, false);
            NpcServiceProvider.get().setShowInTab(handle, false);
            // The generated "dummy_xxxxxxxx" id is not a name anyone should read overhead.
            NpcServiceProvider.get().setNameplateVisible(handle, false);
            LivingEntity entity = NpcServiceProvider.get().getBukkitEntity(handle);
            if (entity != null) {
                AttributeInstance maxHealth = entity.getAttribute(Attribute.MAX_HEALTH);
                if (maxHealth != null) maxHealth.setBaseValue(DUMMY_HEALTH);
                entity.setHealth(DUMMY_HEALTH);
                // Hitbox.isValidTarget only accepts Player victims in ADVENTURE (same rule
                // GameBotNpc.spawn satisfies) — Citizens spawns NPCs in the server default mode,
                // which is why practice hits never registered on the dummies.
                if (entity instanceof Player dummyPlayer) {
                    dummyPlayer.setGameMode(org.bukkit.GameMode.ADVENTURE);
                }
                dummyIds.add(entity.getUniqueId());
                spawnHpLabel(entity);
            }
        }

        private void spawnHpLabel(LivingEntity entity) {
            removeHpLabel();
            int hp = displayHp(entity);
            lastShownHp = hp;
            hpLabel = TextDisplayBuilder.create(hpLabelLocation(entity))
                    .tag(DisplayTags.PRACTICE_DUMMY_HP)
                    .text(formatHp(hp))
                    .billboard(Display.Billboard.CENTER)
                    .defaultBackground(true)
                    .smooth(1, 1)
                    .spawn();
            sweepOrphanHpLabels(entity.getWorld());
        }

        private void removeHpLabel() {
            if (hpLabel != null) {
                hpLabel.remove();
                hpLabel = null;
            }
            lastShownHp = -1;
        }

        private static Location hpLabelLocation(LivingEntity entity) {
            return entity.getLocation().add(0, entity.getHeight() + HP_LABEL_Y_OFFSET, 0);
        }

        private static int displayHp(LivingEntity entity) {
            return Math.max(0, (int) Math.ceil(entity.getHealth()));
        }

        private static Component formatHp(int hp) {
            NamedTextColor color;
            if (hp >= 70) color = NamedTextColor.GREEN;
            else if (hp >= 40) color = NamedTextColor.YELLOW;
            else if (hp >= 15) color = NamedTextColor.GOLD;
            else color = NamedTextColor.RED;
            return Component.text(hp + " ", color)
                    .append(Component.text("❤", NamedTextColor.RED));
        }

        void despawn() {
            removeHpLabel();
            if (handle != null) {
                LivingEntity entity = NpcServiceProvider.get().getBukkitEntity(handle);
                if (entity != null) dummyIds.remove(entity.getUniqueId());
                NpcServiceProvider.get().remove(handle.id());
                handle = null;
            }
        }

        void tick() {
            if (!isSpawnChunkTicking()) {
                if (handle != null || hpLabel != null) {
                    despawn();
                }
                respawnCountdown = -1;
                return;
            }
            if (respawnCountdown > 0) {
                respawnCountdown--;
                if (respawnCountdown == 0) {
                    respawnCountdown = -1;
                    spawn();
                }
                return;
            }
            if (handle == null) {
                spawn();
                return;
            }
            LivingEntity entity = NpcServiceProvider.get().getBukkitEntity(handle);
            if (entity == null || entity.isDead() || !arena.contains(entity.getLocation())) {
                despawn();
                respawnCountdown = DUMMY_RESPAWN_TICKS;
                return;
            }
            if (hpLabel == null || !hpLabel.isValid()) {
                spawnHpLabel(entity);
            } else {
                hpLabel.teleport(hpLabelLocation(entity));
                int hp = displayHp(entity);
                if (hp != lastShownHp) {
                    lastShownHp = hp;
                    hpLabel.text(formatHp(hp));
                }
            }
        }
    }
}
