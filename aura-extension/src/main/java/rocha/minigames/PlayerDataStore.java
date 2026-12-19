package rocha.minigames;

import org.bukkit.configuration.file.YamlConfiguration;
import rocha.aura.api.extension.ExtensionContext;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;

/**
 * Minigame-owned player data (stats, level, rejoin window) in
 * extensions/data/rocha-minigames/stats.yml, keyed by UUID and fully
 * separate from the survival profile: nothing here is inventory, XP
 * or money of the survival. Saves are small and synchronous on the
 * events that change them (kill/death/join/quit), never per tick.
 *
 * <p>Legacy level/stats from the old BedWars SQLite (shop.db,
 * player_levels + global_stats) are imported once, read-only, when
 * the file is found and a SQLite JDBC driver is reachable; the old
 * file is never modified or deleted. When no driver is reachable the
 * import stays pending and is retried next boot, logged honestly.
 */
public final class PlayerDataStore {
    public record Stats(int level, int levelXp, int kills, int deaths,
                        int games, int wins, int beds, int finalKills,
                        int duelWins, int duelLosses) {
        Stats(int level, int levelXp, int kills, int deaths,
              int games, int wins) {
            this(level, levelXp, kills, deaths, games, wins, 0, 0, 0, 0);
        }
        public int nextLevelCost() {
            return PlayerDataStore.nextLevelCost(level);
        }
        public float progress() {
            int cost = nextLevelCost();
            return cost <= 0 ? 0f
                    : Math.max(0f, Math.min(0.999f,
                            levelXp / (float) cost));
        }
    }

    private final ExtensionContext context;
    private final MinigamesConfig config;
    private final File file;
    private YamlConfiguration data;

    public PlayerDataStore(ExtensionContext context,
                           MinigamesConfig config) {
        this.context = context;
        this.config = config;
        this.file = new File(context.dataFolder(), "stats.yml");
    }

    public void load() {
        data = YamlConfiguration.loadConfiguration(file);
        importLegacyDatabase();
    }

    /** Old levels.yml rankup costs. */
    static int nextLevelCost(int level) {
        return switch (Math.max(1, level)) {
            case 1 -> 1000;
            case 2 -> 2000;
            case 3 -> 3000;
            case 4 -> 3500;
            default -> 5000;
        };
    }

    /** Pure level-up rule, tested directly. Returns {level, xpLeft}. */
    static int[] applyLevelXp(int level, int xp, int gain) {
        int nextLevel = Math.max(1, level);
        int nextXp = Math.max(0, xp) + Math.max(0, gain);
        while (nextXp >= nextLevelCost(nextLevel)) {
            nextXp -= nextLevelCost(nextLevel);
            nextLevel++;
        }
        return new int[] {nextLevel, nextXp};
    }

    private String base(UUID playerId) {
        return "players." + playerId;
    }

    public Stats stats(UUID playerId) {
        String base = base(playerId);
        return new Stats(
                Math.max(1, data.getInt(base + ".level", 1)),
                Math.max(0, data.getInt(base + ".level-xp", 0)),
                Math.max(0, data.getInt(base + ".kills", 0)),
                Math.max(0, data.getInt(base + ".deaths", 0)),
                Math.max(0, data.getInt(base + ".games", 0)),
                Math.max(0, data.getInt(base + ".wins", 0)),
                Math.max(0, data.getInt(base + ".beds", 0)),
                Math.max(0, data.getInt(base + ".final-kills", 0)),
                Math.max(0, data.getInt(base + ".duel-wins", 0)),
                Math.max(0, data.getInt(base + ".duel-losses", 0)));
    }

    private void write(UUID playerId, Stats stats) {
        String base = base(playerId);
        data.set(base + ".level", stats.level());
        data.set(base + ".level-xp", stats.levelXp());
        data.set(base + ".kills", stats.kills());
        data.set(base + ".deaths", stats.deaths());
        data.set(base + ".games", stats.games());
        data.set(base + ".wins", stats.wins());
        data.set(base + ".beds", stats.beds());
        data.set(base + ".final-kills", stats.finalKills());
        data.set(base + ".duel-wins", stats.duelWins());
        data.set(base + ".duel-losses", stats.duelLosses());
        save();
    }

    /** Records a kill + level XP; returns the killer's new stats. */
    public Stats recordKill(UUID killerId, int levelXpGain) {
        Stats current = stats(killerId);
        int[] level = applyLevelXp(current.level(), current.levelXp(),
                levelXpGain);
        Stats next = new Stats(level[0], level[1], current.kills() + 1,
                current.deaths(), current.games(), current.wins(),
                current.beds(), current.finalKills(),
                current.duelWins(), current.duelLosses());
        write(killerId, next);
        return next;
    }

    /** Records a death; the new death count keys the kill reward. */
    public Stats recordDeath(UUID victimId) {
        Stats current = stats(victimId);
        Stats next = new Stats(current.level(), current.levelXp(),
                current.kills(), current.deaths() + 1, current.games(),
                current.wins(), current.beds(), current.finalKills(),
                current.duelWins(), current.duelLosses());
        write(victimId, next);
        return next;
    }

    public void recordGame(UUID playerId) {
        Stats current = stats(playerId);
        write(playerId, new Stats(current.level(), current.levelXp(),
                current.kills(), current.deaths(), current.games() + 1,
                current.wins(), current.beds(), current.finalKills(),
                current.duelWins(), current.duelLosses()));
    }

    // ---- BedWars classic / duel stats (separate, own folder) ----

    private Stats withLevelXp(Stats current, int gain) {
        int[] level = applyLevelXp(current.level(), current.levelXp(),
                gain);
        return new Stats(level[0], level[1], current.kills(),
                current.deaths(), current.games(), current.wins(),
                current.beds(), current.finalKills(),
                current.duelWins(), current.duelLosses());
    }

    public void recordBedwarsWin(UUID playerId, int levelXpGain) {
        Stats current = withLevelXp(stats(playerId), levelXpGain);
        write(playerId, new Stats(current.level(), current.levelXp(),
                current.kills(), current.deaths(), current.games(),
                current.wins() + 1, current.beds(),
                current.finalKills(), current.duelWins(),
                current.duelLosses()));
    }

    public void recordBedBroken(UUID playerId, int levelXpGain) {
        Stats current = withLevelXp(stats(playerId), levelXpGain);
        write(playerId, new Stats(current.level(), current.levelXp(),
                current.kills(), current.deaths(), current.games(),
                current.wins(), current.beds() + 1,
                current.finalKills(), current.duelWins(),
                current.duelLosses()));
    }

    /** Final kill also counts as a kill + level XP. */
    public void recordFinalKill(UUID playerId, int levelXpGain) {
        Stats current = withLevelXp(stats(playerId), levelXpGain);
        write(playerId, new Stats(current.level(), current.levelXp(),
                current.kills() + 1, current.deaths(), current.games(),
                current.wins(), current.beds(),
                current.finalKills() + 1, current.duelWins(),
                current.duelLosses()));
    }

    public void recordDuelResult(UUID playerId, boolean won,
                                 int levelXpGain) {
        Stats current = won ? withLevelXp(stats(playerId), levelXpGain)
                : stats(playerId);
        write(playerId, new Stats(current.level(), current.levelXp(),
                current.kills(), current.deaths(), current.games(),
                current.wins(), current.beds(), current.finalKills(),
                current.duelWins() + (won ? 1 : 0),
                current.duelLosses() + (won ? 0 : 1)));
    }

    // ---- rejoin window (match state, never survival profile) ----

    public void markDisconnectedInMatch(UUID playerId, String modeId,
                                        long expiresAtMillis) {
        markDisconnectedInMatch(playerId, modeId, null, expiresAtMillis);
    }

    /** Detail identifies the match/arena to rejoin, when there is one. */
    public void markDisconnectedInMatch(UUID playerId, String modeId,
                                        String detail,
                                        long expiresAtMillis) {
        String base = base(playerId) + ".rejoin";
        data.set(base + ".mode", modeId);
        data.set(base + ".detail", detail);
        data.set(base + ".expires-at", expiresAtMillis);
        save();
    }

    public String rejoinDetail(UUID playerId) {
        return data.getString(base(playerId) + ".rejoin.detail");
    }

    /** Mode to rejoin, or null when absent/expired (expired is cleared). */
    public String rejoinMode(UUID playerId, long nowMillis) {
        String base = base(playerId) + ".rejoin";
        String mode = data.getString(base + ".mode");
        long expires = data.getLong(base + ".expires-at", 0);
        if (mode == null || mode.isBlank()) return null;
        if (expires <= nowMillis) {
            clearRejoin(playerId);
            return null;
        }
        return mode;
    }

    public void clearRejoin(UUID playerId) {
        data.set(base(playerId) + ".rejoin", null);
        save();
    }

    private void save() {
        try {
            context.dataFolder().mkdirs();
            data.save(file);
        } catch (Exception ex) {
            context.logger().warning(
                    "Nao salvou stats.yml: " + ex.getMessage());
        }
    }

    // ---- legacy BedWars SQLite import (read-only, once) ----

    private void importLegacyDatabase() {
        if (data.getBoolean("migration.legacy-db-imported", false))
            return;
        File database = null;
        for (File folder : config.legacyBedWarsFolders()) {
            File candidate = new File(folder, "Cache/shop.db");
            if (candidate.isFile()) { database = candidate; break; }
            candidate = new File(folder, "shop.db");
            if (candidate.isFile()) { database = candidate; break; }
        }
        if (database == null) {
            data.set("migration.legacy-db-imported", true);
            save();
            return;
        }
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (Throwable ignored) {
            context.logger().warning("Stats/nivel antigos achados em "
                    + database.getPath() + " mas sem driver SQLite "
                    + "alcancavel; importacao pendente, arquivo intacto.");
            return;
        }
        int imported = 0;
        String url = "jdbc:sqlite:file:" + database.getAbsolutePath()
                + "?mode=ro";
        try (Connection connection = DriverManager.getConnection(url);
             Statement statement = connection.createStatement()) {
            imported += importLevels(statement);
            imported += importGlobalStats(statement);
        } catch (Exception ex) {
            context.logger().warning("Importacao de stats antigos "
                    + "falhou (arquivo intacto): " + ex.getMessage());
            return;
        }
        data.set("migration.legacy-db-imported", true);
        save();
        context.logger().info("Nivel/stats antigos importados ("
                + imported + " registros) de " + database.getPath()
                + "; arquivo original intacto.");
    }

    private int importLevels(Statement statement) throws Exception {
        int count = 0;
        try (ResultSet rs = statement.executeQuery(
                "SELECT uuid, level, xp FROM player_levels")) {
            while (rs.next()) {
                UUID id = parseUuid(rs.getString(1));
                if (id == null) continue;
                Stats current = stats(id);
                int level = Math.max(current.level(),
                        Math.max(1, rs.getInt(2)));
                int xp = level == current.level()
                        ? Math.max(current.levelXp(), rs.getInt(3))
                        : Math.max(0, rs.getInt(3));
                writeQuiet(id, new Stats(level, xp, current.kills(),
                        current.deaths(), current.games(),
                        current.wins(), current.beds(),
                        current.finalKills(), current.duelWins(),
                        current.duelLosses()));
                count++;
            }
        } catch (Exception missingTable) {
            return count;
        }
        return count;
    }

    private int importGlobalStats(Statement statement) throws Exception {
        int count = 0;
        try (ResultSet rs = statement.executeQuery(
                "SELECT uuid, wins, kills, deaths, games_played "
                        + "FROM global_stats")) {
            while (rs.next()) {
                UUID id = parseUuid(rs.getString(1));
                if (id == null) continue;
                Stats current = stats(id);
                writeQuiet(id, new Stats(current.level(),
                        current.levelXp(),
                        Math.max(current.kills(), rs.getInt(3)),
                        Math.max(current.deaths(), rs.getInt(4)),
                        Math.max(current.games(), rs.getInt(5)),
                        Math.max(current.wins(), rs.getInt(2)),
                        current.beds(), current.finalKills(),
                        current.duelWins(), current.duelLosses()));
                count++;
            }
        } catch (Exception missingTable) {
            return count;
        }
        return count;
    }

    private void writeQuiet(UUID playerId, Stats stats) {
        String base = base(playerId);
        data.set(base + ".level", stats.level());
        data.set(base + ".level-xp", stats.levelXp());
        data.set(base + ".kills", stats.kills());
        data.set(base + ".deaths", stats.deaths());
        data.set(base + ".games", stats.games());
        data.set(base + ".wins", stats.wins());
        data.set(base + ".beds", stats.beds());
        data.set(base + ".final-kills", stats.finalKills());
        data.set(base + ".duel-wins", stats.duelWins());
        data.set(base + ".duel-losses", stats.duelLosses());
    }

    static UUID parseUuid(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /** Idempotency key for one kill reward: unique per victim death. */
    static String killRewardKey(UUID victimId, int victimDeathCount) {
        return "macepvp-kill:" + victimId + ":" + victimDeathCount;
    }

    static List<String> rewardReasons() {
        return List.of("macepvp-kill");
    }
}
