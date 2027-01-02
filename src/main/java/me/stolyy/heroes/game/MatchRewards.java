package me.stolyy.heroes.game;

import me.stolyy.heroes.hero.HeroConfig;
import me.stolyy.heroes.physics.Interactions;
import me.stolyy.heroes.progression.EloCalculator;
import me.stolyy.heroes.progression.HeroLevel;
import me.stolyy.heroes.progression.PlayerStats;
import me.stolyy.heroes.progression.PlayerStatsManager;
import me.stolyy.heroes.progression.ProgressionConfig;
import me.stolyy.heroes.progression.ShardKind;
import me.stolyy.heroes.progression.SkinShards;
import me.stolyy.heroes.util.GameConfigManager;
import me.stolyy.heroes.vfx.cosmetic.CosmeticManager;
import me.stolyy.heroes.vfx.cosmetic.HeroSkin;
import me.stolyy.heroes.vfx.effect.SoundBuilder;
import me.stolyy.heroes.vfx.ui.visual.BoardDisplay;
import me.stolyy.heroes.vfx.ui.visual.Broadcast;
import me.stolyy.heroes.vfx.ui.visual.DiscordStatus;
import me.stolyy.heroes.vfx.ui.visual.HeroNpcSkins;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** Tracks per-match XP, handles level-ups and tokens, and commits end-of-game W/L and ELO. */
final class MatchRewards {
    private static final String MASTER_SKIN_ID = "masterskin";

    private final Game game;
    private final Map<UUID, Map<String, Integer>> xpEarned = new HashMap<>();
    /** Snapshot of each real participant's mode ELO at STARTING so early-leaver penalties stay strictly zero-sum. */
    private final Map<UUID, Integer> initialRatings = new HashMap<>();
    /** ELO already deducted from alive ranked leavers before match end (e.g. 2v2 countdown/mid-game abandon). */
    private final Map<UUID, Integer> preAppliedElo = new HashMap<>();

    MatchRewards(Game game) {
        this.game = game;
    }

    void snapshotInitialRatings() {
        initialRatings.clear();
        if (!game.gameMode().hasElo()) return;
        for (UUID uuid : game.originalTeamMap().keySet()) {
            if (game.isBotParticipant(uuid)) continue;
            initialRatings.put(uuid, PlayerStatsManager.getStats(uuid).getElo(game.gameMode()));
        }
    }

    /**
     * Immediately deducts the match-loss ELO from a ranked player who abandons while alive (including
     * during the 2v2 pre-game countdown) when the match keeps running for their remaining teammate.
     * End-of-match {@link #updateElo} accounts for this pre-applied delta so total match ELO stays zero-sum
     * (if the abandoned teammate clutches the 1v2, they receive the entire opposing + leaver ELO pot).
     */
    void penalizeEarlyLeaver(UUID leaverId, TeamColor leaverTeam) {
        if (!game.gameMode().hasElo()) return;
        if (game.isBotParticipant(leaverId) || preAppliedElo.containsKey(leaverId)) return;

        Map<TeamColor, List<UUID>> teamMembers = realTeamMembers();
        List<UUID> ownTeam = teamMembers.getOrDefault(leaverTeam, List.of());
        if (ownTeam.isEmpty()) return;

        List<UUID> opponents = null;
        for (Map.Entry<TeamColor, List<UUID>> entry : teamMembers.entrySet()) {
            if (entry.getKey() != leaverTeam && entry.getKey() != TeamColor.SPECTATOR && !entry.getValue().isEmpty()) {
                opponents = entry.getValue();
                break;
            }
        }
        if (opponents == null) return;

        int lossDelta = EloCalculator.calculate(game.gameMode(), ratings(opponents), ratings(ownTeam)).loserChange();
        preAppliedElo.put(leaverId, lossDelta);

        Player p = Bukkit.getPlayer(leaverId);
        PlayerStats stats = p != null ? PlayerStatsManager.getStats(p) : PlayerStatsManager.getStats(leaverId);
        stats.recordLoss(game.gameMode(), game.getGamePlayer(leaverId).currentHeroName());
        applyElo(leaverId, lossDelta);
        PlayerStatsManager.saveStats(leaverId);
        PlayerStatsManager.invalidateRankOneCache();
        BoardDisplay.refreshAll();
    }

    void initializePlayerStats(Player player, String heroName) {
        if (heroName == null) {
            throw new IllegalStateException("Cannot initialize player stats for " + player.getName() + " without a hero");
        }
        PlayerStatsManager.getStats(player).setCurrentContext(game.gameMode(), heroName);
    }

    void awardKillXp(Player killer) {
        awardXp(killer, scaleXp(ProgressionConfig.getKillReward()));
    }

    /** Pays the hero they played in this match: someone who left may already be on another one. */
    void awardXp(Player player, int amount) {
        if (amount <= 0) return;
        PlayerStats stats = PlayerStatsManager.getStats(player);
        String heroName = game.getGamePlayer(player.getUniqueId()).currentHeroName();
        if (heroName == null) {
            throw new IllegalStateException("Cannot award XP to " + player.getName() + ": they have no hero in this match");
        }
        xpEarned.computeIfAbsent(player.getUniqueId(), k -> new LinkedHashMap<>())
                .merge(heroName, amount, Integer::sum);
        int oldSmashLevel = stats.smashLevel();
        List<Integer> newLevels = stats.getHeroLevel(heroName).addXp(amount);
        handleLevelUps(player, heroName, newLevels, stats);
        grantSmashLevelTokens(player, stats, oldSmashLevel);
    }

    void recordWinLoss(@Nullable Team winningTeam) {
        for (Map.Entry<UUID, TeamColor> entry : game.originalTeamMap().entrySet()) {
            UUID uuid = entry.getKey();
            if (game.isBotParticipant(uuid)) continue;
            Player p = Bukkit.getPlayer(uuid);
            PlayerStats stats = p != null ? PlayerStatsManager.getStats(p) : PlayerStatsManager.getStats(uuid);
            boolean won = winningTeam != null && entry.getValue() == winningTeam.color();
            if (!preAppliedElo.containsKey(uuid)) {
                String heroName = game.getGamePlayer(uuid).currentHeroName();
                if (won) stats.recordWin(game.gameMode(), heroName);
                else stats.recordLoss(game.gameMode(), heroName);
            }

            if (p == null) continue;
            GamePlayer gamePlayer = game.getGamePlayer(uuid);
            if (game.gameMode() == GameMode.CUSTOM
                    && gamePlayer.leftEarly()
                    && gamePlayer.kills() == 0
                    && gamePlayer.damageDealt() <= 0.0) {
                continue;
            }
            boolean present = !gamePlayer.leftEarly();
            awardXp(p, scaleXp((present ? ProgressionConfig.getGameReward() : 0)
                    + (won ? ProgressionConfig.getWinReward() : 0)));
        }

        sendPersonalStats();
        sendXpSummaries();
        giveBrokenShards();
        rollShardDrops();

        if (game.gameMode().hasElo() && winningTeam != null) {
            updateElo(winningTeam);
        }

        for (UUID uuid : game.originalTeamMap().keySet()) {
            PlayerStatsManager.saveStats(uuid);
        }
    }

    private long countRealOriginalPlayers() {
        return game.originalTeamMap().entrySet().stream()
                .filter(e -> e.getValue() != TeamColor.SPECTATOR)
                .filter(e -> !game.isBotParticipant(e.getKey()))
                .count();
    }

    /**
     * Everyone who played the game to the end gets Broken Shards (progression.yml shards.broken-per-game; 10 forge
     * a Rare Skin Shard) - a guaranteed something every match with at least 2 real players.
     * Solo bot-only games, bots, spectators and leavers get none.
     */
    private void giveBrokenShards() {
        int amount = ProgressionConfig.getBrokenShardsPerGame();
        if (amount <= 0) return;
        if (countRealOriginalPlayers() < 2) return;
        for (Map.Entry<UUID, TeamColor> entry : game.originalTeamMap().entrySet()) {
            if (entry.getValue() == TeamColor.SPECTATOR) continue;
            UUID uuid = entry.getKey();
            if (game.isBotParticipant(uuid)) continue;
            GamePlayer gamePlayer = game.getGamePlayer(uuid);
            if (gamePlayer == null || gamePlayer.leftEarly()) continue;
            Player p = Bukkit.getPlayer(uuid);
            if (p == null || !Interactions.isRealPlayer(p)) continue;

            PlayerStats stats = PlayerStatsManager.getStats(p);
            stats.addBrokenShards(amount);
            int have = stats.getBrokenShards(), need = SkinShards.BROKEN_PER_RARE;
            p.sendMessage(GameConfigManager.getMessage(have >= need ? "shards.broken-earned-ready" : "shards.broken-earned",
                    Map.of("amount", String.valueOf(amount), "have", String.valueOf(have), "need", String.valueOf(need))));
        }
    }

    private void rollShardDrops() {
        if (!ProgressionConfig.isShardsEnabled()) return;
        if (countRealOriginalPlayers() < 2) return;

        double baseChance = ProgressionConfig.getShardBaseChance();
        double pityStep = ProgressionConfig.getShardPityStep();

        for (Map.Entry<UUID, TeamColor> entry : game.originalTeamMap().entrySet()) {
            if (entry.getValue() == TeamColor.SPECTATOR) continue;
            UUID uuid = entry.getKey();
            if (game.isBotParticipant(uuid)) continue;
            GamePlayer gamePlayer = game.getGamePlayer(uuid);
            if (gamePlayer == null || gamePlayer.leftEarly()) continue;
            Player p = Bukkit.getPlayer(uuid);
            if (p == null || !Interactions.isRealPlayer(p)) continue;

            PlayerStats stats = PlayerStatsManager.getStats(p);
            double chance = Math.min(1.0, baseChance + stats.getShardPity() * pityStep);
            if (ThreadLocalRandom.current().nextDouble() < chance) {
                HeroSkin.Rarity rarity = SkinShards.rollDropRarity();
                stats.addShards(ShardKind.RANDOM, rarity, 1);
                stats.resetShardPity();
                p.sendMessage(GameConfigManager.getMessage("shards.drop",
                        Map.of("rarity", SkinShards.formatRarity(rarity))));
                SoundBuilder.of(Sound.ENTITY_EXPERIENCE_ORB_PICKUP).pitch(1.3f).play(p);
            } else {
                stats.incrementShardPity();
            }
        }
    }

    private int scaleXp(int amount) {
        if (game.gameMode() != GameMode.CUSTOM) return amount;
        return (int) Math.round(amount * ProgressionConfig.getCustomXpMultiplier());
    }

    private void grantSmashLevelTokens(Player player, PlayerStats stats, int oldSmashLevel) {
        int cadence = ProgressionConfig.getTokenEveryNLevels();
        if (cadence <= 0) return;
        int earned = stats.smashLevel() / cadence - oldSmashLevel / cadence;
        if (earned <= 0) return;
        stats.addTokens(earned);
        // The level named is the last one that pays a token, which is the level just reached unless
        // one game carried the player past it.
        int milestone = stats.smashLevel() / cadence * cadence;
        player.sendMessage(GameConfigManager.getMessage(
                earned == 1 ? "progression.token-earned" : "progression.tokens-earned",
                Map.of("level", String.valueOf(milestone),
                        "count", String.valueOf(earned),
                        "balance", String.valueOf(stats.getTokenBalance()))));
    }

    private void sendPersonalStats() {
        for (Map.Entry<UUID, TeamColor> entry : game.originalTeamMap().entrySet()) {
            if (entry.getValue() == TeamColor.SPECTATOR) continue;
            GamePlayer gamePlayer = game.getGamePlayer(entry.getKey());
            if (gamePlayer.isBot() || gamePlayer.leftGame()) continue;
            Player p = Bukkit.getPlayer(entry.getKey());
            if (p == null) continue;
            game.visuals().sendPersonalStats(p, gamePlayer, xpEarned.get(entry.getKey()));
        }
    }

    private void sendXpSummaries() {
        for (Map.Entry<UUID, Map<String, Integer>> entry : xpEarned.entrySet()) {
            Player p = Bukkit.getPlayer(entry.getKey());
            if (p == null) continue;
            PlayerStats stats = PlayerStatsManager.getStats(p);
            for (Map.Entry<String, Integer> heroXp : entry.getValue().entrySet()) {
                HeroLevel level = stats.getHeroLevel(heroXp.getKey());
                int required = ProgressionConfig.getXpForLevel(level.level());
                String heroDisplay = HeroConfig.formatName(heroXp.getKey());
                if (required == Integer.MAX_VALUE) {
                    p.sendMessage(Component.text("You earned " + heroXp.getValue() + " XP on "
                            + heroDisplay + ". Level " + level.level() + " (MAX).", NamedTextColor.AQUA));
                } else {
                    int pct = (int) Math.round(100.0 * level.xp() / required);
                    p.sendMessage(Component.text("You earned " + heroXp.getValue() + " XP on "
                            + heroDisplay + ". You are " + level.xp() + "/" + required + " (" + pct
                            + "%) of the way to level " + (level.level() + 1) + ".", NamedTextColor.AQUA));
                }
            }
        }
    }

    private void handleLevelUps(Player player, String heroName, List<Integer> newLevels, PlayerStats stats) {
        String heroDisplay = HeroConfig.formatName(heroName);
        for (int level : newLevels) {
            player.sendMessage(Component.text(heroDisplay + " reached level " + level + "!",
                    NamedTextColor.AQUA));
            if (level == ProgressionConfig.getMasterSkinLevel()) {
                // Granted even when the hero has no Master Skin yet, so it is already owned once one is added.
                stats.grantSkin(heroName, MASTER_SKIN_ID);
                boolean hasMasterSkin = CosmeticManager.findSkin(heroName, MASTER_SKIN_ID) != null;
                if (hasMasterSkin) {
                    stats.setSkinForHero(heroName, MASTER_SKIN_ID);
                    HeroNpcSkins.refresh(player, heroName);
                }
                player.sendMessage(Component.text("You mastered " + heroDisplay
                        + (hasMasterSkin ? " — Master Skin unlocked!" : "!"), NamedTextColor.LIGHT_PURPLE));
                Broadcast.chat(GameConfigManager.getMessage("progression.master-skin-broadcast", Map.of(
                        "player", player.getName(),
                        "hero", heroDisplay,
                        "level", String.valueOf(level))));
                if (!HeroConfig.isAdminOnly(heroName)) {
                    DiscordStatus.postMastery(player.getName(), heroDisplay, level);
                }
            }
        }
    }

    private Map<TeamColor, List<UUID>> realTeamMembers() {
        Map<TeamColor, List<UUID>> teamMembers = new HashMap<>();
        for (Map.Entry<UUID, TeamColor> entry : game.originalTeamMap().entrySet()) {
            if (game.isBotParticipant(entry.getKey())) continue;
            teamMembers.computeIfAbsent(entry.getValue(), k -> new ArrayList<>()).add(entry.getKey());
        }
        return teamMembers;
    }

    private void updateElo(Team winningTeam) {
        Map<TeamColor, List<UUID>> teamMembers = realTeamMembers();

        List<UUID> winners = teamMembers.getOrDefault(winningTeam.color(), List.of());
        if (winners.isEmpty()) return;
        List<Integer> winnerRatings = ratings(winners);

        List<UUID> stayingWinners = winners.stream()
                .filter(u -> !preAppliedElo.containsKey(u))
                .toList();
        int winningTeamLeaverSum = winners.stream()
                .filter(preAppliedElo::containsKey)
                .mapToInt(preAppliedElo::get)
                .sum();

        for (Map.Entry<TeamColor, List<UUID>> entry : teamMembers.entrySet()) {
            if (entry.getKey() == winningTeam.color() || entry.getKey() == TeamColor.SPECTATOR) continue;
            List<UUID> losers = entry.getValue();
            var result = EloCalculator.calculate(game.gameMode(), winnerRatings, ratings(losers));

            int losersNet = 0;
            for (UUID uuid : losers) {
                Integer pre = preAppliedElo.get(uuid);
                if (pre != null) {
                    losersNet += pre;
                } else {
                    applyElo(uuid, result.loserChange());
                    losersNet += result.loserChange();
                }
            }

            if (stayingWinners.isEmpty()) continue;
            // Strictly zero-sum: staying winners split the exact negated sum of all losers and any
            // winning-team early leavers (so a solo 1v2 clutch collects double win Elo + leaver's penalty).
            int winnerPot = -(losersNet + winningTeamLeaverSum);
            int baseShare = winnerPot / stayingWinners.size();
            int remainder = winnerPot - baseShare * stayingWinners.size();
            for (int i = 0; i < stayingWinners.size(); i++) {
                int share = baseShare + (i < Math.abs(remainder) ? Integer.signum(remainder) : 0);
                applyElo(stayingWinners.get(i), share);
            }
        }
    }

    private List<Integer> ratings(List<UUID> uuids) {
        List<Integer> result = new ArrayList<>(uuids.size());
        for (UUID uuid : uuids) {
            Integer snap = initialRatings.get(uuid);
            result.add(snap != null ? snap : PlayerStatsManager.getStats(uuid).getElo(game.gameMode()));
        }
        return result;
    }

    private void applyElo(UUID uuid, int change) {
        PlayerStats stats = PlayerStatsManager.getStats(uuid);
        int oldElo = stats.getElo(game.gameMode());
        stats.addElo(game.gameMode(), change);
        Player p = Bukkit.getPlayer(uuid);
        if (p != null) sendEloChange(p, oldElo, stats.getElo(game.gameMode()));
    }

    private void sendEloChange(Player p, int oldElo, int newElo) {
        int delta = newElo - oldElo;
        NamedTextColor deltaColor = delta >= 0 ? NamedTextColor.GREEN : NamedTextColor.RED;
        String sign = delta >= 0 ? "+" : "";
        p.sendMessage(Component.text("Elo: ", NamedTextColor.GRAY)
                .append(Component.text(oldElo + " → " + newElo, NamedTextColor.WHITE))
                .append(Component.text(" (" + sign + delta + ")", deltaColor)));
    }
}
