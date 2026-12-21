package rocha.minigames;

import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import rocha.aura.api.extension.ExtensionContext;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Extension config (extensions/data/rocha-minigames/config.yml, ids in
 * English, comments PT/EN). First boot writes the documented default;
 * later boots only add missing keys and never overwrite an owner edit.
 *
 * <p>Migration: when the new config is still at defaults, values from
 * the old embedded BedWars are adopted read-only (nothing is deleted):
 * lobby world/spawn from the old BedWars config.yml lobbyLoc, FFA
 * world/arenas/shared spawns from the old RochaMinigames config.yml,
 * and the saved kits from its kits.yml (copied once into this data
 * folder). Old profile defaults are seeded verbatim under defaults/
 * (LegacyDefaults) and never overwritten; arena/shop/upgrade files
 * of the owner win over the seeded copy. Worlds are provisioned by
 * ProfileWorlds from the old world pack; nothing is fabricated.
 */
public final class MinigamesConfig {
    public record Point(double x, double y, double z,
                        float yaw, float pitch) {}
    public record Bounds(int minX, int minY, int minZ,
                         int maxX, int maxY, int maxZ) {
        boolean contains(double x, double y, double z) {
            return x >= minX && x <= maxX && z >= minZ && z <= maxZ
                    && y > minY + 1;
        }
    }

    private final ExtensionContext context;
    private String lobbyWorld = "lobby2";
    private String arenaWorld = "minigames";
    private Point lobbySpawn;
    private List<Point> maceSpawns = List.of();
    private Bounds maceBounds;
    private long killRewardCents = 500;
    private int killLevelXp = 10;
    private int rejoinWindowSeconds = 300;
    private boolean announceJoin = true;
    private boolean visualLevelBar = true;
    private File legacyKitFile;
    // BedWars classic + duel, old profile defaults (config.yml
    // countdowns, rewards.yml, levels.yml, generators.yml).
    private int bedwarsCountdownSeconds = 40;
    private int bedwarsRespawnSeconds = 5;
    private int bedwarsMatchLimitMinutes = 12;
    private int bedwarsBedBreakMinutes = 6;
    private long bedwarsWinRewardCents = 9000;
    private long bedwarsBedRewardCents = 6000;
    private long bedwarsFinalKillRewardCents = 4000;
    private long bedwarsKillRewardCents = 1000;
    private int bedwarsWinLevelXp = 100;
    private int bedwarsBedLevelXp = 15;
    private int bedwarsFinalKillLevelXp = 15;
    private int ironSeconds = 2;
    private int goldSeconds = 6;
    private int diamondSeconds = 30;
    private int emeraldSeconds = 70;
    private int duelInviteExpireSeconds = 30;
    private int duelCountdownSeconds = 3;
    private int duelTimeLimitSeconds = 300;
    private long duelWinRewardCents = 500;
    private int duelWinLevelXp = 25;
    private List<ArenaDef> arenas = List.of();
    private List<String> arenaWorlds = List.of();
    private List<String> duelArenaIds = List.of("wild_04", "wild_05");
    private final List<String> migrationNotes = new ArrayList<>();
    private boolean inventedMarcoSignature;
    private Map<String, LegacyDefaults.Price> shopPrices = Map.of();
    private Map<String, int[]> upgradeCosts = Map.of();
    private LegacyDefaults.TrapSettings trapSettings =
            new LegacyDefaults.TrapSettings(1, 1, 3);
    private String serverIp = "";
    private String poweredBy = "";

    /** FFA mode from the old RochaMinigames config (wild arena). */
    public record FfaMode(String id, String display, String icon,
                          String arenaId) {}
    /** Wild arena: center + bounds in the minigames world. */
    public record FfaArena(String id, Point center, Bounds bounds) {}
    private List<FfaMode> ffaModes = List.of();
    private Map<String, FfaArena> ffaArenas = Map.of();
    private List<Point> sharedSpawns = List.of();

    public MinigamesConfig(ExtensionContext context) {
        this.context = context;
    }

    public void load() {
        LegacyDefaults.seed(context);
        ensureDefaultFile();
        context.reloadConfig();
        FileConfiguration config = context.config();
        inventedMarcoSignature = detectInventedSignature(config);
        boolean changed = addMissingDefaults(config);
        changed |= restoreProfileDefaults(config);
        migrateLegacy(config);
        migrateMarco3(config);
        loadFfaConfig();
        loadShopAndUpgrades();
        if (changed || config.getBoolean("migration.legacy-checked",
                false) == false) {
            config.set("migration.legacy-checked", true);
            context.saveConfig();
        }
        read(config);
    }

    public void reload() {
        load();
    }

    private void read(FileConfiguration config) {
        lobbyWorld = text(config.getString("lobby.world"), "lobby2");
        arenaWorld = text(config.getString("macepvp.world"), "minigames");
        lobbySpawn = point(config, "lobby.spawn");
        List<Point> spawns = new ArrayList<>();
        if (config.isConfigurationSection("macepvp.spawns")) {
            var section = config.getConfigurationSection("macepvp.spawns");
            List<String> keys = new ArrayList<>(section.getKeys(false));
            keys.sort(MinigamesConfig::compareNumeric);
            for (String key : keys) {
                Point point = point(config, "macepvp.spawns." + key);
                if (point != null) spawns.add(point);
            }
        }
        maceSpawns = List.copyOf(spawns);
        maceBounds = bounds(config, "macepvp.bounds");
        killRewardCents = Math.max(0,
                config.getLong("rewards.kill-coins-cents", 500));
        killLevelXp = Math.max(0,
                config.getInt("rewards.kill-level-xp", 10));
        rejoinWindowSeconds = Math.max(0,
                config.getInt("rejoin.window-seconds", 300));
        announceJoin = config.getBoolean("macepvp.announce-join", true);
        visualLevelBar = config.getBoolean("level.visual-bar", true);
        bedwarsCountdownSeconds = clamp(
                config.getInt("bedwars.countdown-seconds", 40), 3, 120);
        bedwarsRespawnSeconds = clamp(
                config.getInt("bedwars.respawn-seconds", 5), 0, 30);
        bedwarsMatchLimitMinutes = clamp(
                config.getInt("bedwars.match-limit-minutes", 12), 5, 120);
        bedwarsBedBreakMinutes = clamp(
                config.getInt("bedwars.bed-break-minutes", 6), 0, 120);
        bedwarsWinRewardCents = Math.max(0,
                config.getLong("bedwars.win-reward-cents", 9000));
        bedwarsBedRewardCents = Math.max(0,
                config.getLong("bedwars.bed-reward-cents", 6000));
        bedwarsFinalKillRewardCents = Math.max(0, config.getLong(
                "bedwars.final-kill-reward-cents", 4000));
        bedwarsWinLevelXp = Math.max(0,
                config.getInt("bedwars.win-level-xp", 100));
        bedwarsKillRewardCents = Math.max(0, config.getLong(
                "bedwars.kill-reward-cents", 1000));
        bedwarsBedLevelXp = Math.max(0,
                config.getInt("bedwars.bed-level-xp", 15));
        bedwarsFinalKillLevelXp = Math.max(0, config.getInt(
                "bedwars.final-kill-level-xp", 15));
        ironSeconds = clamp(config.getInt(
                "bedwars.generators.iron-seconds", 2), 1, 60);
        goldSeconds = clamp(config.getInt(
                "bedwars.generators.gold-seconds", 6), 1, 120);
        diamondSeconds = clamp(config.getInt(
                "bedwars.generators.diamond-seconds", 30), 5, 300);
        emeraldSeconds = clamp(config.getInt(
                "bedwars.generators.emerald-seconds", 70), 5, 600);
        duelInviteExpireSeconds = clamp(
                config.getInt("duel.invite-expire-seconds", 30), 5, 300);
        duelCountdownSeconds = clamp(
                config.getInt("duel.countdown-seconds", 3), 0, 30);
        duelTimeLimitSeconds = clamp(
                config.getInt("duel.time-limit-seconds", 300), 30, 3600);
        duelWinRewardCents = Math.max(0,
                config.getLong("duel.win-reward-cents", 500));
        duelWinLevelXp = Math.max(0,
                config.getInt("duel.win-level-xp", 25));
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    static int compareNumeric(String a, String b) {
        try {
            return Integer.compare(Integer.parseInt(a),
                    Integer.parseInt(b));
        } catch (NumberFormatException ex) {
            return a.compareTo(b);
        }
    }

    private static String text(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private Point point(FileConfiguration config, String path) {
        if (!config.isConfigurationSection(path)) return null;
        return new Point(config.getDouble(path + ".x"),
                config.getDouble(path + ".y"),
                config.getDouble(path + ".z"),
                (float) config.getDouble(path + ".yaw"),
                (float) config.getDouble(path + ".pitch"));
    }

    private Bounds bounds(FileConfiguration config, String path) {
        if (!config.isConfigurationSection(path)) return null;
        return new Bounds(config.getInt(path + ".min-x"),
                config.getInt(path + ".min-y"),
                config.getInt(path + ".min-z"),
                config.getInt(path + ".max-x"),
                config.getInt(path + ".max-y"),
                config.getInt(path + ".max-z"));
    }

    // ---- default file + missing keys (owner edits preserved) ----

    private void ensureDefaultFile() {
        File file = new File(context.dataFolder(), "config.yml");
        if (file.isFile() && file.length() > 0) return;
        try {
            Files.createDirectories(context.dataFolder().toPath());
            Files.writeString(file.toPath(), DEFAULT_CONFIG,
                    StandardCharsets.UTF_8);
        } catch (Exception ex) {
            context.logger().warning(
                    "Nao escreveu config padrao: " + ex.getMessage());
        }
    }

    private boolean addMissingDefaults(FileConfiguration config) {
        boolean changed = false;
        changed |= missing(config, "lobby.world", "lobby2");
        changed |= missing(config, "macepvp.world", "minigames");
        changed |= missing(config, "macepvp.announce-join", true);
        changed |= missing(config, "rewards.kill-coins-cents", 500);
        changed |= missing(config, "rewards.kill-level-xp", 10);
        changed |= missing(config, "rejoin.window-seconds", 300);
        changed |= missing(config, "level.visual-bar", true);
        changed |= missing(config, "bedwars.countdown-seconds", 40);
        changed |= missing(config, "bedwars.respawn-seconds", 5);
        changed |= missing(config, "bedwars.match-limit-minutes", 12);
        changed |= missing(config, "bedwars.bed-break-minutes", 6);
        changed |= missing(config, "bedwars.win-reward-cents", 9000);
        changed |= missing(config, "bedwars.bed-reward-cents", 6000);
        changed |= missing(config,
                "bedwars.final-kill-reward-cents", 4000);
        changed |= missing(config, "bedwars.win-level-xp", 100);
        changed |= missing(config,
                "bedwars.generators.iron-seconds", 2);
        changed |= missing(config,
                "bedwars.generators.gold-seconds", 6);
        changed |= missing(config,
                "bedwars.generators.diamond-seconds", 30);
        changed |= missing(config,
                "bedwars.generators.emerald-seconds", 70);
        changed |= missing(config, "bedwars.kill-reward-cents", 1000);
        changed |= missing(config, "bedwars.bed-level-xp", 15);
        changed |= missing(config, "bedwars.final-kill-level-xp", 15);
        changed |= missing(config, "duel.invite-expire-seconds", 30);
        changed |= missing(config, "duel.countdown-seconds", 3);
        changed |= missing(config, "duel.time-limit-seconds", 300);
        changed |= missing(config, "duel.win-reward-cents", 500);
        changed |= missing(config, "duel.win-level-xp", 25);
        return changed;
    }

    private boolean missing(FileConfiguration config, String path,
                            Object value) {
        if (config.contains(path)) return false;
        config.set(path, value);
        return true;
    }

    // ---- legacy migration (read-only, adopt only over defaults) ----

    /** Candidate legacy folders, newest layout first. */
    List<File> legacyRochaFolders() {
        List<File> out = new ArrayList<>();
        File dataParent = context.dataFolder().getParentFile();
        if (dataParent != null) {
            out.add(new File(dataParent,
                    "BedWarsAndMinigames/RochaMinigames"));
            out.add(new File(dataParent, "rocha-minigames-legacy"));
        }
        File plugins = pluginsFolder();
        if (plugins != null) out.add(new File(plugins, "RochaMinigames"));
        return out;
    }

    List<File> legacyBedWarsFolders() {
        List<File> out = new ArrayList<>();
        File dataParent = context.dataFolder().getParentFile();
        if (dataParent != null)
            out.add(new File(dataParent,
                    "BedWarsAndMinigames/BedWars1058"));
        File plugins = pluginsFolder();
        if (plugins != null) out.add(new File(plugins, "BedWars1058"));
        return out;
    }

    private File pluginsFolder() {
        File hostData = context.plugin().getDataFolder();
        return hostData == null ? null : hostData.getParentFile();
    }

    private void migrateLegacy(FileConfiguration config) {
        if (config.getBoolean("migration.legacy-checked", false)) {
            legacyKitFile = existingKitFile();
            return;
        }
        // Old BedWars config: lobbyLoc = x,y,z,yaw,pitch,world.
        for (File folder : legacyBedWarsFolders()) {
            File file = new File(folder, "config.yml");
            if (!file.isFile()) continue;
            YamlConfiguration legacy =
                    YamlConfiguration.loadConfiguration(file);
            String lobbyLoc = legacy.getString("lobbyLoc");
            Point spawn = parseLobbyLoc(lobbyLoc);
            String world = lobbyLocWorld(lobbyLoc);
            if (world != null && isDefault(config, "lobby.world",
                    "lobby2"))
                config.set("lobby.world", world);
            if (spawn != null && !config.isConfigurationSection(
                    "lobby.spawn"))
                writePoint(config, "lobby.spawn", spawn);
            if (spawn != null || world != null) {
                context.logger().info("Lobby antigo reaproveitado de "
                        + file.getPath() + " (nada apagado).");
                break;
            }
        }
        // Old RochaMinigames config: FFA world, mace arena, spawns.
        for (File folder : legacyRochaFolders()) {
            File file = new File(folder, "config.yml");
            if (!file.isFile()) continue;
            YamlConfiguration legacy =
                    YamlConfiguration.loadConfiguration(file);
            String world = legacy.getString("world");
            if (world != null && !world.isBlank()
                    && isDefault(config, "macepvp.world", "minigames"))
                config.set("macepvp.world", world.trim());
            String arenaId = legacy.getString("modes.mace_pvp.arena");
            if (arenaId != null) {
                String base = "arenas." + arenaId;
                List<?> center = legacy.getList(base + ".center");
                List<?> min = legacy.getList(base + ".min");
                List<?> max = legacy.getList(base + ".max");
                if (center != null && center.size() >= 3
                        && !config.isConfigurationSection(
                                "macepvp.spawns")) {
                    double cx = number(center.get(0));
                    double cy = number(center.get(1));
                    double cz = number(center.get(2));
                    int index = 1;
                    for (Object raw : legacy.getList("shared-spawns",
                            List.of())) {
                        if (!(raw instanceof List<?> offset)
                                || offset.size() < 3) continue;
                        writePoint(config, "macepvp.spawns." + index++,
                                new Point(cx + number(offset.get(0)) + 0.5,
                                        cy + number(offset.get(1)),
                                        cz + number(offset.get(2)) + 0.5,
                                        0f, 0f));
                    }
                }
                if (min != null && max != null && min.size() >= 3
                        && max.size() >= 3 && !config
                                .isConfigurationSection("macepvp.bounds")) {
                    config.set("macepvp.bounds.min-x",
                            (int) number(min.get(0)));
                    config.set("macepvp.bounds.min-y",
                            (int) number(min.get(1)));
                    config.set("macepvp.bounds.min-z",
                            (int) number(min.get(2)));
                    config.set("macepvp.bounds.max-x",
                            (int) number(max.get(0)));
                    config.set("macepvp.bounds.max-y",
                            (int) number(max.get(1)));
                    config.set("macepvp.bounds.max-z",
                            (int) number(max.get(2)));
                }
            }
            context.logger().info("Config FFA antiga reaproveitada de "
                    + file.getPath() + " (nada apagado).");
            break;
        }
        legacyKitFile = existingKitFile();
    }

    /** Saved MacePvP kit: own kits.yml first, legacy copy adopted once. */
    private File existingKitFile() {
        File own = new File(context.dataFolder(), "kits.yml");
        if (own.isFile()) return own;
        for (File folder : legacyRochaFolders()) {
            File legacy = new File(folder, "kits.yml");
            if (!legacy.isFile()) continue;
            try {
                Files.copy(legacy.toPath(), own.toPath());
                context.logger().info("Kit FFA antigo copiado de "
                        + legacy.getPath() + " (original intacto).");
                return own;
            } catch (Exception ex) {
                context.logger().warning("Nao copiou kit antigo: "
                        + ex.getMessage());
                return legacy;
            }
        }
        // No owner/legacy kit: seed the old profile kits verbatim
        // (mace_pvp/nodebuff/axe_pvp); owner edits are preserved.
        File seeded = LegacyDefaults.seeded(context,
                "RochaMinigames/kits.yml");
        if (seeded.isFile()) {
            try {
                Files.copy(seeded.toPath(), own.toPath());
                context.logger().info("Kits padrao do perfil antigo "
                        + "semeados em kits.yml.");
            } catch (Exception ex) {
                context.logger().warning("Nao semeou kits padrao: "
                        + ex.getMessage());
            }
        }
        return own;
    }

    private boolean isDefault(FileConfiguration config, String path,
                              String fallback) {
        String value = config.getString(path);
        return value == null || value.isBlank()
                || value.trim().equalsIgnoreCase(fallback);
    }

    static Point parseLobbyLoc(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String[] parts = raw.replace("[", "").replace("]", "")
                .split(",");
        if (parts.length < 6) return null;
        try {
            return new Point(Double.parseDouble(parts[0].trim()),
                    Double.parseDouble(parts[1].trim()),
                    Double.parseDouble(parts[2].trim()),
                    Float.parseFloat(parts[3].trim()),
                    Float.parseFloat(parts[4].trim()));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    static String lobbyLocWorld(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String[] parts = raw.replace("[", "").replace("]", "")
                .split(",");
        if (parts.length < 6) return null;
        String world = parts[parts.length - 1].trim();
        return world.isBlank() ? null : world;
    }

    static double number(Object value) {
        return value instanceof Number n ? n.doubleValue() : 0;
    }

    void writePoint(FileConfiguration config, String path, Point point) {
        config.set(path + ".x", point.x());
        config.set(path + ".y", point.y());
        config.set(path + ".z", point.z());
        config.set(path + ".yaw", (double) point.yaw());
        config.set(path + ".pitch", (double) point.pitch());
    }

    /** Admin setup writes go through here so config stays one file. */
    public void saveLobbySpawn(Point point) {
        writePoint(context.config(), "lobby.spawn", point);
        context.saveConfig();
        lobbySpawn = point;
    }

    public void saveMaceSpawn(int index, Point point) {
        writePoint(context.config(), "macepvp.spawns." + index, point);
        context.saveConfig();
        read(context.config());
    }

    public String lobbyWorld() { return lobbyWorld; }
    public String arenaWorld() { return arenaWorld; }
    public Point lobbySpawn() { return lobbySpawn; }
    public List<Point> maceSpawns() { return maceSpawns; }
    public Bounds maceBounds() { return maceBounds; }
    public long killRewardCents() { return killRewardCents; }
    public int killLevelXp() { return killLevelXp; }
    public int rejoinWindowSeconds() { return rejoinWindowSeconds; }
    public boolean announceJoin() { return announceJoin; }
    public boolean visualLevelBar() { return visualLevelBar; }
    public File kitFile() {
        return legacyKitFile == null
                ? new File(context.dataFolder(), "kits.yml")
                : legacyKitFile;
    }

    /**
     * Profile worlds claimed with the host: the old profile worlds
     * (lobby2, minigames, snow_islands*, speedway) plus any owner
     * arena world, so the host session/gate covers the minigame.
     * The invented Marco worlds (bedwars/duel) are not claimed.
     */
    public List<String> profileWorlds() {
        List<String> worlds = new ArrayList<>();
        List<String> all = new ArrayList<>(List.of(lobbyWorld,
                arenaWorld));
        all.addAll(ProfileWorlds.PROFILE_WORLDS);
        all.addAll(arenaWorlds);
        for (String world : all)
            if (worlds.stream().noneMatch(world::equalsIgnoreCase))
                worlds.add(world);
        return worlds;
    }

    public boolean inventedMarcoSignature() {
        return inventedMarcoSignature;
    }
    public List<FfaMode> ffaModes() { return ffaModes; }
    public FfaMode ffaMode(String id) {
        for (FfaMode mode : ffaModes)
            if (mode.id().equalsIgnoreCase(id)) return mode;
        return null;
    }
    public FfaArena ffaArena(String id) {
        return id == null ? null : ffaArenas.get(id);
    }
    public List<Point> sharedSpawns() { return sharedSpawns; }
    public Map<String, LegacyDefaults.Price> shopPrices() {
        return shopPrices;
    }
    public Map<String, int[]> upgradeCosts() { return upgradeCosts; }
    public LegacyDefaults.TrapSettings trapSettings() {
        return trapSettings;
    }
    /** Sidebar identity from the owner's BedWars config.yml. */
    public String serverIp() { return serverIp; }
    public String poweredBy() { return poweredBy; }
    public long bedwarsKillRewardCents() {
        return bedwarsKillRewardCents;
    }
    public int bedwarsBedLevelXp() { return bedwarsBedLevelXp; }
    public int bedwarsFinalKillLevelXp() {
        return bedwarsFinalKillLevelXp;
    }
    public int bedwarsCountdownSeconds() {
        return bedwarsCountdownSeconds;
    }
    public int bedwarsRespawnSeconds() { return bedwarsRespawnSeconds; }
    public int bedwarsMatchLimitMinutes() {
        return bedwarsMatchLimitMinutes;
    }
    public int bedwarsBedBreakMinutes() {
        return bedwarsBedBreakMinutes;
    }
    public long bedwarsWinRewardCents() { return bedwarsWinRewardCents; }
    public long bedwarsBedRewardCents() { return bedwarsBedRewardCents; }
    public long bedwarsFinalKillRewardCents() {
        return bedwarsFinalKillRewardCents;
    }
    public int bedwarsWinLevelXp() { return bedwarsWinLevelXp; }
    public int ironSeconds() { return ironSeconds; }
    public int goldSeconds() { return goldSeconds; }
    public int diamondSeconds() { return diamondSeconds; }
    public int emeraldSeconds() { return emeraldSeconds; }
    public int duelInviteExpireSeconds() {
        return duelInviteExpireSeconds;
    }
    public int duelCountdownSeconds() { return duelCountdownSeconds; }
    public int duelTimeLimitSeconds() { return duelTimeLimitSeconds; }
    public long duelWinRewardCents() { return duelWinRewardCents; }
    public int duelWinLevelXp() { return duelWinLevelXp; }
    /** Playable arenas: owner, then legacy, then seeded defaults.
     *  No generated arena is ever appended. */
    public List<ArenaDef> arenas() { return arenas; }
    public List<String> duelArenaIds() { return duelArenaIds; }
    public List<String> migrationNotes() {
        return List.copyOf(migrationNotes);
    }

    /** Server root (parent of plugins/), where world folders live. */
    File serverRoot() {
        File plugins = pluginsFolder();
        return plugins == null ? null : plugins.getParentFile();
    }

    /** World on disk in either layout (Paper dimensions with
     *  regions, or legacy folder), or already loaded. A dimension
     *  world has no root level.dat and must still be detected. */
    boolean worldFolderExists(String worldName) {
        if (Worlds.resolve(worldName) != null) return true;
        java.nio.file.Path container = org.bukkit.Bukkit
                .getWorldContainer().toPath();
        // Existing dimension inside the main level, whatever path
        // Paper reports for the level/dimension folder.
        java.nio.file.Path levelDir = Worlds.levelRoot();
        if (levelDir != null && ProfileWorlds.hasRegionFiles(
                ProfileWorlds.folder(container, levelDir, worldName)))
            return true;
        // Container-relative dimension layout fallback.
        if (ProfileWorlds.hasRegionFiles(container.resolve("dimensions")
                .resolve("minecraft")
                .resolve(Worlds.pathOf(worldName))))
            return true;
        java.io.File legacy = new java.io.File(container.toFile(),
                Worlds.pathOf(worldName));
        return ProfileWorlds.hasRegionFiles(legacy.toPath())
                || new java.io.File(legacy, "level.dat").isFile();
    }

    // ---- profile restoration migration ----

    /** Marco 2/3 invented-default signature still in the config:
     *  generated bedwars/duel worlds or invented Mace spawns. Used
     *  only as part of the invented-platform proof. */
    private boolean detectInventedSignature(
            FileConfiguration config) {
        if ("bedwars".equalsIgnoreCase(
                config.getString("bedwars.world", ""))
                || "duel".equalsIgnoreCase(
                        config.getString("duel.world", "")))
            return true;
        if (config.isConfigurationSection("macepvp.spawns")) {
            var section = config.getConfigurationSection(
                    "macepvp.spawns");
            for (String key : section.getKeys(false))
                if (config.getDouble("macepvp.spawns." + key + ".y")
                        == 65.0)
                    return true;
        }
        return false;
    }

    /**
     * One-time restoration: values still at the Marco invented
     * defaults return to the old profile defaults (countdowns,
     * rewards, generators, rejoin); an owner-changed value is
     * preserved. Config is backed up first; the invented
     * bedwars/duel world keys are dropped (worlds themselves are
     * preserved on disk, just no longer used).
     */
    private boolean restoreProfileDefaults(
            FileConfiguration config) {
        if (config.getBoolean("migration.profile-restored", false))
            return false;
        try {
            File own = new File(context.dataFolder(), "config.yml");
            if (own.isFile())
                MigrationBackup.backupOnce(context.dataFolder(),
                        "before-profile-restore", List.of(own));
        } catch (Exception ex) {
            context.logger().warning("Backup pre-restauracao falhou: "
                    + ex.getMessage());
        }
        boolean changed = false;
        changed |= restoreValue(config, "rejoin.window-seconds",
                120, 300);
        changed |= restoreValue(config, "bedwars.countdown-seconds",
                10, 40);
        changed |= restoreValue(config, "bedwars.match-limit-minutes",
                30, 12);
        changed |= restoreValue(config, "bedwars.bed-break-minutes",
                20, 6);
        changed |= restoreValue(config, "bedwars.win-reward-cents",
                1000, 9000);
        changed |= restoreValue(config, "bedwars.bed-reward-cents",
                250, 6000);
        changed |= restoreValue(config,
                "bedwars.final-kill-reward-cents", 250, 4000);
        changed |= restoreValue(config, "bedwars.win-level-xp",
                50, 100);
        changed |= restoreValue(config,
                "bedwars.generators.gold-seconds", 8, 6);
        changed |= restoreValue(config,
                "bedwars.generators.emerald-seconds", 60, 70);
        if ("bedwars".equalsIgnoreCase(
                config.getString("bedwars.world", ""))) {
            config.set("bedwars.world", null);
            changed = true;
        }
        if ("duel".equalsIgnoreCase(
                config.getString("duel.world", ""))) {
            config.set("duel.world", null);
            changed = true;
        }
        config.set("migration.profile-restored", true);
        context.logger().info("Defaults do perfil antigo restaurados "
                + "(valores inventados dos Marcos voltaram ao "
                + "padrao; edicao do dono preservada).");
        return true;
    }

    private boolean restoreValue(FileConfiguration config, String path,
                                 long invented, long profile) {
        if (config.contains(path)
                && config.getLong(path) == invented) {
            config.set(path, profile);
            return true;
        }
        return false;
    }

    /** FFA modes/arenas/shared spawns from the old RochaMinigames
     *  config: legacy owner file first, seeded default second. */
    private void loadFfaConfig() {
        File source = null;
        for (File folder : legacyRochaFolders()) {
            File file = new File(folder, "config.yml");
            if (file.isFile()) { source = file; break; }
        }
        if (source == null)
            source = LegacyDefaults.seeded(context,
                    "RochaMinigames/config.yml");
        List<FfaMode> modes = new ArrayList<>();
        Map<String, FfaArena> arenasById = new LinkedHashMap<>();
        List<Point> shared = new ArrayList<>();
        if (source != null && source.isFile()) {
            YamlConfiguration yaml = YamlConfiguration
                    .loadConfiguration(source);
            var modesSection = yaml.getConfigurationSection("modes");
            if (modesSection != null)
                for (String id : modesSection.getKeys(false))
                    modes.add(new FfaMode(id,
                            text(yaml.getString("modes." + id
                                    + ".display"), id),
                            text(yaml.getString("modes." + id
                                    + ".icon"), "IRON_SWORD"),
                            text(yaml.getString("modes." + id
                                    + ".arena"), "")));
            var arenasSection = yaml.getConfigurationSection("arenas");
            if (arenasSection != null)
                for (String id : arenasSection.getKeys(false)) {
                    List<?> center = yaml.getList(
                            "arenas." + id + ".center");
                    List<?> min = yaml.getList("arenas." + id + ".min");
                    List<?> max = yaml.getList("arenas." + id + ".max");
                    if (center == null || center.size() < 3) continue;
                    Bounds bounds = min != null && max != null
                            && min.size() >= 3 && max.size() >= 3
                            ? new Bounds((int) number(min.get(0)),
                                    (int) number(min.get(1)),
                                    (int) number(min.get(2)),
                                    (int) number(max.get(0)),
                                    (int) number(max.get(1)),
                                    (int) number(max.get(2)))
                            : null;
                    arenasById.put(id, new FfaArena(id, new Point(
                            number(center.get(0)),
                            number(center.get(1)),
                            number(center.get(2)), 0f, 0f), bounds));
                }
            for (Object raw : yaml.getList("shared-spawns",
                    List.of()))
                if (raw instanceof List<?> offset
                        && offset.size() >= 3)
                    shared.add(new Point(number(offset.get(0)),
                            number(offset.get(1)),
                            number(offset.get(2)), 0f, 0f));
            List<String> duel = yaml.getStringList("duel.arenas");
            if (!duel.isEmpty()) duelArenaIds = List.copyOf(duel);
        }
        // Old profile order: Mace, NoDebuff, Axe.
        List<String> order = List.of("mace_pvp", "nodebuff",
                "axe_pvp");
        modes.sort((a, b) -> Integer.compare(
                order.indexOf(a.id()) < 0 ? 99 : order.indexOf(a.id()),
                order.indexOf(b.id()) < 0 ? 99
                        : order.indexOf(b.id())));
        ffaModes = List.copyOf(modes);
        ffaArenas = Map.copyOf(arenasById);
        sharedSpawns = List.copyOf(shared);
    }

    /** Shop prices + upgrade costs: legacy owner file wins over
     *  the seeded default (custom prices are imported, not lost). */
    private void loadShopAndUpgrades() {
        File shop = LegacyDefaults.preferLegacy(this, context,
                "shop.yml", "shop.yml");
        shopPrices = LegacyDefaults.shopPrices(shop);
        File upgrades = LegacyDefaults.preferLegacy(this, context,
                "upgrades2.yml", "upgrades2.yml");
        upgradeCosts = LegacyDefaults.upgradeCosts(upgrades);
        trapSettings = LegacyDefaults.trapSettings(upgrades);
        File bedwarsConfig = LegacyDefaults.preferLegacy(this,
                context, "config.yml", "config.yml");
        if (bedwarsConfig != null && bedwarsConfig.isFile()) {
            YamlConfiguration yaml = YamlConfiguration
                    .loadConfiguration(bedwarsConfig);
            serverIp = text(yaml.getString("server-ip"), "");
            poweredBy = text(yaml.getString("powered-by"), "");
        }
        if (!shopPrices.isEmpty())
            migrationNotes.add("Precos da loja lidos de "
                    + shop.getName() + " (" + shopPrices.size()
                    + " itens; preco customizado preservado).");
    }

    /**
     * Arena detection in the master format, owner first, legacy
     * second, seeded profile defaults last; an arena is playable
     * only with a complete config AND its real world on disk
     * (dimension or legacy layout). No generated arena is appended:
     * without a real arena the mode is unavailable, never faked.
     * Callable again after world provisioning.
     */
    public void detectArenas() {
        List<ArenaDef> detected = new ArrayList<>();
        List<String> worlds = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        List<File> folders = new ArrayList<>();
        folders.add(new File(context.dataFolder(), "arenas"));
        for (File folder : legacyBedWarsFolders())
            folders.add(new File(folder, "Arenas"));
        folders.add(new File(LegacyDefaults.seeded(context,
                "Arenas/snow_islands.yml").getParentFile().getPath()));
        for (File folder : folders) {
            File[] files = folder.isDirectory()
                    ? folder.listFiles((dir, name) -> name
                            .toLowerCase(Locale.ROOT).endsWith(".yml"))
                    : null;
            if (files == null) continue;
            java.util.Arrays.sort(files);
            for (File file : files) {
                String id = file.getName().substring(0,
                        file.getName().length() - 4);
                if (!seen.add(id.toLowerCase(Locale.ROOT))) continue;
                YamlConfiguration yaml = YamlConfiguration
                        .loadConfiguration(file);
                String world = text(yaml.getString("world"), id);
                ArenaDef def = ArenaDef.parse(id, world, yaml);
                if (!def.playable()) {
                    migrationNotes.add("Arena " + id
                            + " incompleta (" + String.join(", ",
                                    def.issues())
                            + "); nao usada, arquivo intacto.");
                    continue;
                }
                if (!worldFolderExists(world)) {
                    migrationNotes.add("Arena " + id
                            + " tem config mas o mundo nao existe; "
                            + "nao usada (sem fingir partida).");
                    continue;
                }
                detected.add(def);
                worlds.add(world);
            }
        }
        arenas = List.copyOf(detected);
        arenaWorlds = List.copyOf(worlds);
    }

    /**
     * Marco 3 migration, once: back up legacy files before adopting
     * anything (originals untouched) and write the report. Arena
     * detection itself runs on every boot (detectArenas).
     */
    private void migrateMarco3(FileConfiguration config) {
        migrationNotes.clear();
        detectArenas();
        if (config.getBoolean("migration.marco3-checked", false))
            return;
        List<File> legacyFiles = new ArrayList<>();
        for (File folder : legacyBedWarsFolders()) {
            File arenasFolder = new File(folder, "Arenas");
            File[] files = arenasFolder.isDirectory()
                    ? arenasFolder.listFiles((dir, name) -> name
                            .toLowerCase(Locale.ROOT).endsWith(".yml"))
                    : null;
            if (files != null)
                for (File file : files) legacyFiles.add(file);
            for (String name : List.of("shop.yml", "config.yml")) {
                File file = new File(folder, name);
                if (file.isFile()) legacyFiles.add(file);
            }
            break;
        }
        for (File folder : legacyRochaFolders()) {
            for (String name : List.of("config.yml", "kits.yml")) {
                File file = new File(folder, name);
                if (file.isFile()) legacyFiles.add(file);
            }
            break;
        }
        try {
            File ownConfig = new File(context.dataFolder(),
                    "config.yml");
            List<File> toBackup = new ArrayList<>(legacyFiles);
            if (ownConfig.isFile()) toBackup.add(ownConfig);
            var result = MigrationBackup.backupOnce(
                    context.dataFolder(), "legacy-before-marco3",
                    toBackup);
            List<String> report = new ArrayList<>();
            report.add("Migracao BedWars (perfil antigo restaurado)");
            report.add("Backup em: " + result.folder().getPath()
                    + " (" + result.copied().size()
                    + " arquivos copiados; originais intactos)");
            report.addAll(migrationNotes);
            report.add("Mundos: pacote do perfil baixado pela "
                    + "extensao; mundo do dono preservado; nenhuma "
                    + "arena/plataforma gerada.");
            MigrationBackup.writeReport(context.dataFolder(), report);
        } catch (Exception ex) {
            context.logger().warning("Backup da migracao falhou "
                    + "(originais intactos): " + ex.getMessage());
            return;
        }
        config.set("migration.marco3-checked", true);
        context.saveConfig();
    }

    static String normalizeId(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9_-]", "-");
    }

    private static final String DEFAULT_CONFIG = """
            # BedWars & Minigames - extensao do AuraEssentials Lite
            # BedWars & Minigames - AuraEssentials Lite extension
            #
            # IDs em ingles; edite os valores, o plugin nao sobrescreve.
            # English ids; edit the values, the plugin never overwrites.
            # Processo antigo restaurado: a extensao baixa sozinha o
            # pacote de mundos do perfil (lobby2 construido, minigames
            # com wild_01..05, snow_islands/solo/trios, speedway),
            # semeia os defaults antigos em defaults/ e os NPCs padrao
            # do lobby2. Mundo/config/NPC do dono nunca e sobrescrito.
            # Old process restored: the extension downloads the profile
            # world pack itself, seeds the old defaults under defaults/
            # and the lobby2 default NPCs. Owner worlds/config/NPCs are
            # never overwritten.

            lobby:
              # Mundo de entrada dos minigames / Minigames entry world
              world: lobby2
              # spawn: x/y/z/yaw/pitch (sem isto usa 0,0,0 do perfil;
              # /minigames admin setlobby salva onde voce esta)

            macepvp:
              # Mundo FFA/duelo (wild_01 Mace, wild_02 NoDebuff,
              # wild_03 Axe, wild_04/05 duelo) / FFA+duel world
              world: minigames
              announce-join: true

            rewards:
              # Moeda do servidor por kill FFA, centavos (nunca credito)
              kill-coins-cents: 500
              kill-level-xp: 10

            rejoin:
              # Janela de reconexao (rejoin-time antigo: 300s)
              window-seconds: 300

            level:
              # Barra de nivel so visual (nao toca no XP real)
              visual-bar: true

            bedwars:
              # Arenas reais: defaults/bedwars1058/Arenas + mundo do
              # pacote (Solo/Duplas/Trios). Sem arena gerada.
              # Contagem antiga: 40s (25s meia arena, 5s cheia)
              countdown-seconds: 40
              respawn-seconds: 5
              # Eventos antigos: camas 360s, fim apos dragoes ~720s
              match-limit-minutes: 12
              bed-break-minutes: 6
              # rewards.yml antigo, em centavos / old rewards, cents
              win-reward-cents: 9000
              bed-reward-cents: 6000
              final-kill-reward-cents: 4000
              kill-reward-cents: 1000
              # levels.yml antigo / old level XP
              win-level-xp: 100
              bed-level-xp: 15
              final-kill-level-xp: 15
              generators:
                # generators.yml antigo / old generator delays
                iron-seconds: 2
                gold-seconds: 6
                diamond-seconds: 30
                emerald-seconds: 70

            duel:
              # Arenas wild_04/wild_05, kits Mace/NoDebuff/Axe
              invite-expire-seconds: 30
              countdown-seconds: 3
              time-limit-seconds: 300
              win-reward-cents: 500
              win-level-xp: 25
            """;
}
