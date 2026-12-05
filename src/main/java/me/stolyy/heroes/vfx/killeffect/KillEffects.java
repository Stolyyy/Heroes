package me.stolyy.heroes.vfx.killeffect;

import me.stolyy.heroes.Heroes;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Kill effects: a cosmetic each player picks ({@code /killeffect}) that plays on whoever they kill. Choices are
 * saved to {@code plugins/Heroes/kill-effects.yml}. No unlocks yet - every effect is available to everyone.
 *
 * <p>The effect plays where the victim died. A void kill (they fell off the map) plays at the last spot they were
 * standing on instead, so it's actually seen.
 */
public final class KillEffects {
    /** Every effect, by id. */
    private static final Map<String, KillEffect> EFFECTS = new LinkedHashMap<>();
    private static final Map<UUID, String> selected = new ConcurrentHashMap<>();
    /** Where each player last stood on solid ground (for void kills). */
    private static final Map<UUID, Location> lastGround = new ConcurrentHashMap<>();
    private static File file;

    /** A kill effect: plays on a copy of the victim at {@code at}; {@code velocity} is how they were moving. */
    public interface KillEffect {
        String id();
        String displayName();
        void play(LivingEntity victim, Location at, Vector velocity);
    }

    private KillEffects() {}

    public static void init(Heroes plugin) {
        // Kill-effect arrows (Pincushion) fly for real: they pass through bodies and players instead of hitting them.
        plugin.getServer().getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler(ignoreCancelled = true)
            public void onHit(org.bukkit.event.entity.ProjectileHitEvent e) {
                if (e.getHitEntity() != null && e.getEntity().getPersistentDataContainer().has(KillFx.TAG)) e.setCancelled(true);
            }
        }, plugin);
        register(new MissileKillEffect());  // Tinman
        register(new WebbedKillEffect());   // Spooderman
        register(new FragOutKillEffect());  // Skullfire (replaced Hellfire, which is kept in the code)
        register(new ShiverMeBonesKillEffect()); // Skullfire's Crossbones skin (dynamite, blown into bones)
        register(new ThinAirKillEffect());   // Voidcrawler (his weapon, out of a tear in reality)
        register(new KonKillEffect());      // Pokita (Chainsaw Man)
        register(new ScopedKillEffect());   // Railgunner
        register(new KrakenKillEffect());   // Gravy Jones
        register(new PincushionKillEffect());  // GreenHood
        register(new SoulBurstKillEffect());   // Bug (Hollow Knight)
        register(new PartysOverKillEffect());  // Cake Monster
        register(new TurretKillEffect());      // Punishgers
        register(new SnapKillEffect());        // general, unlocks at Smash level 80
        register(new UnworthyKillEffect());    // general, unlocks at Smash level 100
        register(new TradingCardKillEffect()); // general showpiece (special unlock TBD)
        register(new PopUpBookKillEffect());   // general showpiece (special unlock TBD)
        register(new CurtainCallKillEffect()); // general showpiece (special unlock TBD)
        register(new WantedPosterKillEffect()); // general showpiece (special unlock TBD)
        register(new ShenronKillEffect());      // the Eternal Dragon (special unlock TBD)
        TerminatorKillEffects.all().forEach(KillEffects::register); // Tinmanator (time displacement, liquid metal)
        RosterKillEffects.all().forEach(KillEffects::register); // Botmon, Bulk, Flush, Marauder, Mr Monster, Shoop
        register(new ShieldGuillotineKillEffect()); // Sgt
        PugKillEffects.all().forEach(KillEffects::register); // Pug (dogpile, walkies, funeral, fetch)
        BasicKillEffects.all().forEach(KillEffects::register); // the general ones
        FunKillEffects.all().forEach(KillEffects::register);   // wrecking ball, fireworks, color splash, ...
        ModelKillEffects.all().forEach(KillEffects::register); // animated-model effects
        file = new File(plugin.getDataFolder(), "kill-effects.yml");
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        for (String key : yml.getKeys(false)) {
            try {
                String id = yml.getString(key);
                if ("freeze".equals(id)) id = "shatteredice"; // Freeze was removed: Shattered Ice is Cryomancer's effect now
                if (id != null && (EFFECTS.containsKey(id) || AUTO.equals(id))) selected.put(UUID.fromString(key), id);
            } catch (IllegalArgumentException ignored) {
                // not a UUID
            }
        }
        // Track where everyone last stood on the ground (cheap: every 5 ticks).
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getGameMode() == GameMode.SPECTATOR || p.isDead()) continue;
                if (p.isOnGround()) lastGround.put(p.getUniqueId(), p.getLocation().clone());
            }
        }, 20L, 5L);
        KillFx.cleanupLeftovers();
    }

    private static void register(KillEffect effect) {
        EFFECTS.put(effect.id(), effect);
    }

    public static Set<String> ids() {
        return EFFECTS.keySet();
    }

    public static @Nullable KillEffect get(String id) {
        return id == null ? null : EFFECTS.get(id.toLowerCase(Locale.ROOT));
    }

    /** The "Auto" pick: the effect that goes with your hero or skin, else a random one you own. */
    public static final String AUTO = "auto";

    /** Skin -> the effect owning it unlocks (hero, skin id, effect). */
    private record SkinEffect(String hero, java.util.function.Predicate<String> skin, String effect) {}
    private static final java.util.List<SkinEffect> SKIN_EFFECTS = java.util.List.of(
            new SkinEffect("skullfire", "crossbones"::equals, "shivermebones"),
            new SkinEffect("cryomancer", "sakuramancer"::equals, "springbloom"),
            new SkinEffect("spooderman", id -> {
                var s = me.stolyy.heroes.vfx.cosmetic.CosmeticManager.resolveSkin("spooderman", id);
                return s != null && s.getRarity() == me.stolyy.heroes.vfx.cosmetic.HeroSkin.Rarity.LEGENDARY;
            }, "spiderverseportal"));

    /**
     * What Auto plays for {@code player} right now: the effect their equipped skin unlocks, else one of their hero's
     * own effects, else a random effect they have unlocked (null if they have none).
     */
    public static @Nullable KillEffect autoPick(Player player) {
        java.util.concurrent.ThreadLocalRandom r = java.util.concurrent.ThreadLocalRandom.current();
        String hero = me.stolyy.heroes.hero.HeroManager.getHeroName(player);
        if (hero != null) {
            hero = hero.toLowerCase(Locale.ROOT);
            var skin = me.stolyy.heroes.vfx.cosmetic.CosmeticManager.resolveEffectiveSkin(player, hero);
            String skinId = skin != null ? skin.getId() : "default";
            for (SkinEffect se : SKIN_EFFECTS) {
                if (!se.hero().equals(hero) || !se.skin().test(skinId)) continue;
                KillEffect e = EFFECTS.get(se.effect());
                if (e != null && isUnlocked(player, e)) return e;
            }
            java.util.List<KillEffect> own = new java.util.ArrayList<>();
            for (Map.Entry<String, String> h : HERO_OF.entrySet()) {
                KillEffect e = EFFECTS.get(h.getKey());
                if (h.getValue().equals(hero) && e != null && isUnlocked(player, e)) own.add(e);
            }
            if (!own.isEmpty()) return own.get(r.nextInt(own.size()));
        }
        java.util.List<KillEffect> any = new java.util.ArrayList<>();
        for (KillEffect e : EFFECTS.values()) if (isUnlocked(player, e)) any.add(e);
        return any.isEmpty() ? null : any.get(r.nextInt(any.size()));
    }

    public static @Nullable String selectedId(UUID player) {
        return selected.get(player);
    }

    /** Picks an effect (null = none) and saves it. */
    public static void select(UUID player, @Nullable String id) {
        if (id == null) selected.remove(player);
        else selected.put(player, id.toLowerCase(Locale.ROOT));
        save();
    }

    private static void save() {
        if (file == null) return;
        YamlConfiguration yml = new YamlConfiguration();
        selected.forEach((uuid, id) -> yml.set(uuid.toString(), id));
        try {
            yml.save(file);
        } catch (IOException e) {
            Heroes.getInstance().getLogger().warning("Couldn't save kill-effects.yml: " + e.getMessage());
        }
    }

    /** A kill was credited: play the killer's effect on the victim, if they picked one. */
    /** Hero kill effects unlock at this hero level; the general ones are open to everyone. */
    public static final int HERO_UNLOCK_LEVEL = 10;
    /** Effect id -> the hero id (heroes/&lt;id&gt;.yml) whose level unlocks it. */
    private static final Map<String, String> HERO_OF = Map.ofEntries(
            Map.entry("shatteredice", "cryomancer"), Map.entry("missile", "tinman"), Map.entry("webbed", "spooderman"),
            Map.entry("fragout", "skullfire"), Map.entry("hellfire", "skullfire"),
            Map.entry("outofthinair", "voidcrawler"),
            Map.entry("vaporized", "karakot"), Map.entry("kon", "pochita"),
            Map.entry("scoped", "railgunner"), Map.entry("shieldguillotine", "sgt"),
            Map.entry("hitandrun", "botmon"), Map.entry("carcrush", "bulk"), Map.entry("masspunch", "flush"),
            Map.entry("sabertoss", "marauder"), Map.entry("monsterdoor", "mrmonster"), Map.entry("immafirin", "shoop"),
            Map.entry("pincushion", "greenhood"), Map.entry("partysover", "cakemonster"), Map.entry("comicpanel", "redpool"),
            Map.entry("timedisplacement", "tinmanator"), Map.entry("liquidmetal", "tinmanator"), Map.entry("sentry", "punishgers"),
            Map.entry("kraken", "gravyjones"), Map.entry("soulburst", "bug"), Map.entry("dogpile", "pug"), Map.entry("walkies", "pug"),
            Map.entry("funeral", "pug"), Map.entry("fetch", "pug"));

    /** The hero id whose level unlocks this effect, or null for a general effect. */
    public static @Nullable String heroOf(KillEffect effect) {
        return HERO_OF.get(effect.id());
    }

    /** General effects that need a Smash level instead (effect id -> level). */
    private static final Map<String, Integer> SMASH_LEVEL = Map.of("snap", 80, "unworthy", 100, "northstarrecalls", 150);

    /** A special unlock: the check and its "Locked - reach ..." text. */
    private record Rule(java.util.function.Predicate<me.stolyy.heroes.progression.PlayerStats> test, String text) {}

    /** The 3D-model showpieces' special unlocks. */
    private static final Map<String, Rule> RULES = Map.ofEntries(
            Map.entry("knockoutko", new Rule(s -> s.totalKills() >= 300, "300 kills")),
            Map.entry("quillink", new Rule(s -> s.totalKills() >= 1000, "1000 kills")),
            Map.entry("plantfoodfeasting", new Rule(s -> s.totalKills() >= 1000, "1000 kills")),
            Map.entry("fogenvelop", new Rule(s -> s.totalKills() >= 500, "500 kills")),
            Map.entry("decimation", new Rule(s -> s.totalKills() >= 2000, "2000 kills")), // 1000 past the top kill unlock
            Map.entry("wantedposter", new Rule(s -> s.totalKills() >= 750, "750 kills")),
            Map.entry("abducted", new Rule(s -> s.voidKills() >= 50, "50 void kills")),
            Map.entry("tradingcard", new Rule(s -> shardSkins(s) >= 10, "own 10 skins from Skin Shards")),
            Map.entry("popupbook", new Rule(s -> s.totalWins() + s.totalLosses() >= 250, "250 games played")),
            Map.entry("curtaincall", new Rule(s -> s.totalWins() + s.totalLosses() >= 500, "500 games played")),
            Map.entry("solarember", new Rule(s -> s.totalWins() >= 150, "150 wins")),
            Map.entry("midnightlord", new Rule(s -> s.totalDamage() >= 200_000, "200,000 damage dealt")),
            Map.entry("cultistritual", new Rule(s -> s.totalDeaths() >= 1000, "1000 deaths")),
            Map.entry("ascendant", new Rule(s -> heroesAt(s, 20) >= 3, "level 20 on 3 heroes")),
            Map.entry("springbloom", new Rule(s -> s.ownsSkin("cryomancer", "sakuramancer"), "own the Blossomancer skin (Cryomancer)")),
            Map.entry("quicksand", new Rule(s -> s.voidKills() >= 100, "100 void kills")),
            Map.entry("bubblybubble", new Rule(s -> s.totalDeaths() >= 400, "400 deaths")),
            Map.entry("arcadegameover", new Rule(s -> s.totalDeaths() >= 600, "600 deaths")),
            Map.entry("sharkattack", new Rule(s -> s.totalWins() >= 75, "75 wins")),
            Map.entry("disintegration", new Rule(s -> s.totalDamage() >= 100_000, "100,000 damage dealt")),
            Map.entry("featherscatter", new Rule(s -> heroesAt(s, 20) >= 1, "level 20 on any hero")),
            Map.entry("constellation", new Rule(s -> heroesAt(s, 10) >= 4, "level 10 on 4 heroes")),
            Map.entry("tentaclegrasp", new Rule(s -> s.getHeroLevel("gravyjones").level() >= 5, "Gravy Jones level 5")),
            Map.entry("ashestoashes", new Rule(s -> s.getHeroLevel("tinmanator").level() >= 15, "Tinmanator level 15")),
            Map.entry("prismaticlight", new Rule(s -> heroesAt(s, 15) >= 5, "level 15 on 5 heroes")),
            Map.entry("jadecrystallize", new Rule(KillEffects::rankOne, "rank #1 in any mode")),
            // Skin-unlocked effects: owning the skin unlocks the effect (usable on any hero).
            Map.entry("shivermebones", new Rule(s -> s.ownsSkin("skullfire", "crossbones"), "own the Rattle Me Bones skin (Skullfire)")),
            Map.entry("spiderverseportal", new Rule(KillEffects::ownsLegendarySpooderman, "own any legendary Spooderman skin")),
            Map.entry("comicpanel", new Rule(s -> s.getHeroLevel("redpool").level() >= 20, "Redpool level 20")),
            Map.entry("outofthinair", new Rule(s -> s.getHeroLevel("voidcrawler").level() >= 20, "Voidcrawler level 20")));
    /** Showpieces whose unlock isn't decided yet: ops only (for testing). */
    private static final java.util.Set<String> SPECIAL_TBD = java.util.Set.of(
            "shenron"); // the Eternal Dragon: unlock TBD

    /** Owns at least one legendary Spooderman skin (Spider-Verse Portal's unlock). */
    private static boolean ownsLegendarySpooderman(me.stolyy.heroes.progression.PlayerStats s) {
        for (var skin : me.stolyy.heroes.vfx.cosmetic.CosmeticManager.selectableSkins("spooderman")) {
            if (skin.getRarity() == me.stolyy.heroes.vfx.cosmetic.HeroSkin.Rarity.LEGENDARY && s.ownsSkin("spooderman", skin.getId())) return true;
        }
        return false;
    }

    /** How many rare/legendary skins (the ones Skin Shards give) they own, over every hero. */
    private static int shardSkins(me.stolyy.heroes.progression.PlayerStats s) {
        int n = 0;
        for (String h : me.stolyy.heroes.hero.HeroConfig.getAvailableNames()) {
            for (var skin : me.stolyy.heroes.vfx.cosmetic.CosmeticManager.selectableSkins(h)) {
                if (skin.getRarity() != null && s.ownsSkin(h, skin.getId())) n++;
            }
        }
        return n;
    }

    private static int heroesAt(me.stolyy.heroes.progression.PlayerStats s, int level) {
        int n = 0;
        for (String h : roster()) if (s.getHeroLevel(h).level() >= level) n++;
        return n;
    }

    private static boolean rankOne(me.stolyy.heroes.progression.PlayerStats s) {
        for (me.stolyy.heroes.game.GameMode mode : me.stolyy.heroes.game.GameMode.values()) {
            var top = me.stolyy.heroes.progression.PlayerStatsManager.getTopPlayers(mode, 1);
            if (!top.isEmpty() && top.get(0).name().equalsIgnoreCase(s.lastKnownName())) return true;
        }
        return false;
    }
    /** Effects that need EVERY hero at a level (effect id -> level): the big flex ones. */
    private static final Map<String, Integer> ALL_HEROES_LEVEL = Map.of("colorsplash", 5);

    /** The heroes that count for "every hero" (not the template or admin-only ones). */
    private static java.util.List<String> roster() {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String h : me.stolyy.heroes.hero.HeroConfig.getAvailableNames()) {
            if (!h.equals("default") && !me.stolyy.heroes.hero.HeroConfig.isAdminOnly(h)) out.add(h);
        }
        return out;
    }

    /**
     * A hero's effect needs that hero at {@link #HERO_UNLOCK_LEVEL}; some general ones need a Smash level; the rest
     * are always open.
     */
    public static boolean isUnlocked(Player player, KillEffect effect) {
        if (player.isOp()) return true; // ops can try every effect (testing)
        var stats = me.stolyy.heroes.progression.PlayerStatsManager.getStats(player);
        Integer all = ALL_HEROES_LEVEL.get(effect.id());
        if (all != null) {
            for (String h : roster()) if (stats.getHeroLevel(h).level() < all) return false;
            return true;
        }
        Integer smash = SMASH_LEVEL.get(effect.id());
        if (smash != null) return stats.smashLevel() >= smash;
        Rule rule = RULES.get(effect.id());
        if (rule != null) return rule.test().test(stats);
        if (SPECIAL_TBD.contains(effect.id())) return player.isOp();
        String hero = heroOf(effect);
        if (hero == null) return true;
        return stats.getHeroLevel(hero).level() >= HERO_UNLOCK_LEVEL;
    }

    /** What unlocks it, for "Locked - reach ..." text: "Smash level 80", "Pug level 10", or null if it's open. */
    public static @Nullable String requirement(KillEffect effect) {
        Integer all = ALL_HEROES_LEVEL.get(effect.id());
        if (all != null) return "level " + all + " on every hero";
        Integer smash = SMASH_LEVEL.get(effect.id());
        if (smash != null) return "Smash level " + smash;
        Rule rule = RULES.get(effect.id());
        if (rule != null) return rule.text();
        if (SPECIAL_TBD.contains(effect.id())) return "a special unlock (coming soon)";
        String hero = heroOf(effect);
        return hero == null ? null : me.stolyy.heroes.hero.HeroConfig.formatName(hero) + " level " + HERO_UNLOCK_LEVEL;
    }

    public static void onKill(@Nullable Entity killer, LivingEntity victim) {
        if (!(killer instanceof Player p)) return;
        String id = selected.get(killer.getUniqueId());
        KillEffect effect = AUTO.equals(id) ? autoPick(p) : get(id);
        if (effect == null || !isUnlocked(p, effect)) return;
        KillFx.owner = p;
        try {
            play(effect, victim);
        } finally {
            KillFx.owner = null;
        }
    }

    /** Plays an effect on {@code victim} where they are now (or their last ground spot after a void fall). */
    public static void play(KillEffect effect, LivingEntity victim) {
        Location at = victim.getLocation().clone();
        Vector velocity = victim.getVelocity().clone();
        if (fellIntoVoid(victim)) {
            Location ground = lastGround.get(victim.getUniqueId());
            if (ground == null || ground.getWorld() != at.getWorld()) return; // nowhere sensible to show it
            at = ground.clone();
            velocity = new Vector();
        }
        try {
            effect.play(victim, at, velocity);
        } catch (RuntimeException e) {
            Heroes.getInstance().getLogger().warning("Kill effect '" + effect.id() + "' failed: " + e);
        }
    }

    /**
     * Plays {@code effect} at {@code at} for a preview, on a body dressed as a random hero from the live roster
     * ({@code plugins/Heroes/heroes/*.yml}) - so you see it on real heroes, not on yourself. Returns the hero's id.
     */
    public static String preview(KillEffect effect, Player viewer, Location at, Vector velocity) {
        String hero = randomHero();
        KillFx.previewGear = heroGear(hero);
        KillFx.owner = viewer;
        KillFx.previewHero = hero;
        try {
            effect.play(viewer, at, velocity);
        } finally {
            KillFx.previewGear = null;
            KillFx.owner = null;
            KillFx.previewHero = null;
        }
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(new File(Heroes.getInstance().getDataFolder(), "heroes/" + hero + ".yml"));
        return cfg.getString("name", hero);
    }

    private static String randomHero() {
        File dir = new File(Heroes.getInstance().getDataFolder(), "heroes");
        File[] ymls = dir.listFiles((d, name) -> name.endsWith(".yml") && !name.equals("default.yml"));
        if (ymls == null || ymls.length == 0) return "bulk";
        String name = ymls[java.util.concurrent.ThreadLocalRandom.current().nextInt(ymls.length)].getName();
        return name.substring(0, name.length() - 4).toLowerCase(Locale.ROOT);
    }

    /** Previews {@code effect} 3 blocks in front of {@code player}, facing them (from {@code air}: 6 blocks up). */
    public static String previewInFront(Player player, KillEffect effect, boolean air) {
        Location at = player.getLocation().add(player.getLocation().getDirection().setY(0).normalize().multiply(3));
        at.setYaw(player.getLocation().getYaw() + 180);
        if (air) at.add(0, 6, 0);
        return preview(effect, player, at, air ? new Vector(0, 0.2, 0) : new Vector());
    }

    /** All effects, in menu order (as registered). */
    public static java.util.Collection<KillEffect> all() {
        return EFFECTS.values();
    }

    /** A hero's default look: head model, dyed armor from its yml, held item. */
    static org.bukkit.inventory.ItemStack[] heroGear(String hero) {
        org.bukkit.inventory.ItemStack[] gear = new org.bukkit.inventory.ItemStack[6];
        File yml = new File(Heroes.getInstance().getDataFolder(), "heroes/" + hero + ".yml");
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(yml);
        String asset = cfg.getString("name", hero); // pack keys use the hero's name (pochita.yml is "Pokita")
        gear[0] = me.stolyy.heroes.vfx.effect.ItemBuilder.from(org.bukkit.Material.SPONGE).modelData(asset, "head", "default").build();
        gear[4] = me.stolyy.heroes.vfx.effect.ItemBuilder.from(org.bukkit.Material.STICK).modelData(asset, "item", "default").build();
        String[] keys = {"chest", "legs", "boots"};
        org.bukkit.Material[] mats = {org.bukkit.Material.LEATHER_CHESTPLATE, org.bukkit.Material.LEATHER_LEGGINGS, org.bukkit.Material.LEATHER_BOOTS};
        for (int i = 0; i < 3; i++) {
            org.bukkit.inventory.ItemStack piece = new org.bukkit.inventory.ItemStack(mats[i]);
            String rgb = cfg.getString("skins.default.armor." + keys[i]);
            if (rgb != null && piece.getItemMeta() instanceof org.bukkit.inventory.meta.LeatherArmorMeta meta) {
                String[] p = rgb.split(",");
                try {
                    meta.setColor(org.bukkit.Color.fromRGB(Integer.parseInt(p[0].trim()), Integer.parseInt(p[1].trim()), Integer.parseInt(p[2].trim())));
                    piece.setItemMeta(meta);
                } catch (RuntimeException ignored) {
                    // bad colour in the yml: plain leather
                }
            }
            gear[1 + i] = piece;
        }
        return gear;
    }

    /** Nothing solid anywhere below them (and they're under their last ground spot): they went off the map. */
    public static boolean fellIntoVoid(LivingEntity victim) {
        Location at = victim.getLocation();
        if (at.getY() < at.getWorld().getMinHeight()) return true;
        Location ground = lastGround.get(victim.getUniqueId());
        if (ground != null && ground.getWorld() == at.getWorld() && at.getY() > ground.getY() - 6) return false;
        int floor = at.getWorld().getMinHeight();
        for (int y = at.getBlockY(); y >= floor; y--) {
            Block b = at.getWorld().getBlockAt(at.getBlockX(), y, at.getBlockZ());
            if (b.getType().isSolid()) return false;
        }
        return true;
    }

    // ---- calls from the game loop (playtest/4.0.1b API) ----

    /** Kill placement uses {@link #fellIntoVoid}; nothing to remember per tick. */
    public static void recordGround(Player player) {}

    public static void clearGround(UUID entity) {}

    public static void clearPlayer(UUID player) {}

    public static void shutdown() {}

    /** The game already knows whether it was a void death; the effect works that out from the victim itself. */
    public static void onKill(@Nullable Entity killer, LivingEntity victim, boolean voidDeath) {
        onKill(killer, victim);
    }}
