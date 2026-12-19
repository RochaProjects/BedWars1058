package rocha.minigames;

import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import rocha.aura.api.extension.ExtensionContext;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Extension config (extensions/data/rocha-minigames/config.yml, ids in
 * English, comments PT/EN). First boot writes the documented default;
 * later boots only add missing keys and never overwrite an owner edit.
 *
 * <p>Migration: when the new config is still at defaults, values from
 * the old embedded BedWars are adopted read-only (nothing is deleted):
 * lobby world/spawn from the old BedWars config.yml lobbyLoc, FFA
 * world/arena bounds/shared spawns from the old RochaMinigames
 * config.yml, and the saved MacePvP kit from its kits.yml (copied
 * once into this data folder). Worlds themselves are never touched:
 * an existing lobby2/minigames world is reused as-is; a missing one
 * is created by the service with a playable default.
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
    private int rejoinWindowSeconds = 120;
    private boolean announceJoin = true;
    private boolean visualLevelBar = true;
    private File legacyKitFile;
    // Marco 3: BedWars classic + duel.
    private String bedwarsWorld = "bedwars";
    private String duelWorld = "duel";
    private int bedwarsCountdownSeconds = 10;
    private int bedwarsRespawnSeconds = 5;
    private int bedwarsMatchLimitMinutes = 30;
    private int bedwarsBedBreakMinutes = 20;
    private long bedwarsWinRewardCents = 1000;
    private long bedwarsBedRewardCents = 250;
    private long bedwarsFinalKillRewardCents = 250;
    private int bedwarsWinLevelXp = 50;
    private int ironSeconds = 2;
    private int goldSeconds = 8;
    private int diamondSeconds = 30;
    private int emeraldSeconds = 60;
    private int duelInviteExpireSeconds = 30;
    private int duelCountdownSeconds = 3;
    private int duelTimeLimitSeconds = 300;
    private long duelWinRewardCents = 500;
    private int duelWinLevelXp = 25;
    private List<ArenaDef> arenas = List.of();
    private List<String> arenaWorlds = List.of();
    private List<String> legacyDuelArenaIds = List.of();
    private final List<String> migrationNotes = new ArrayList<>();

    public MinigamesConfig(ExtensionContext context) {
        this.context = context;
    }

    public void load() {
        ensureDefaultFile();
        context.reloadConfig();
        FileConfiguration config = context.config();
        boolean changed = addMissingDefaults(config);
        migrateLegacy(config);
        migrateMarco3(config);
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
                config.getInt("rejoin.window-seconds", 120));
        announceJoin = config.getBoolean("macepvp.announce-join", true);
        visualLevelBar = config.getBoolean("level.visual-bar", true);
        bedwarsWorld = text(config.getString("bedwars.world"),
                "bedwars");
        duelWorld = text(config.getString("duel.world"), "duel");
        bedwarsCountdownSeconds = clamp(
                config.getInt("bedwars.countdown-seconds", 10), 3, 120);
        bedwarsRespawnSeconds = clamp(
                config.getInt("bedwars.respawn-seconds", 5), 0, 30);
        bedwarsMatchLimitMinutes = clamp(
                config.getInt("bedwars.match-limit-minutes", 30), 5, 120);
        bedwarsBedBreakMinutes = clamp(
                config.getInt("bedwars.bed-break-minutes", 20), 0, 120);
        bedwarsWinRewardCents = Math.max(0,
                config.getLong("bedwars.win-reward-cents", 1000));
        bedwarsBedRewardCents = Math.max(0,
                config.getLong("bedwars.bed-reward-cents", 250));
        bedwarsFinalKillRewardCents = Math.max(0, config.getLong(
                "bedwars.final-kill-reward-cents", 250));
        bedwarsWinLevelXp = Math.max(0,
                config.getInt("bedwars.win-level-xp", 50));
        ironSeconds = clamp(config.getInt(
                "bedwars.generators.iron-seconds", 2), 1, 60);
        goldSeconds = clamp(config.getInt(
                "bedwars.generators.gold-seconds", 8), 1, 120);
        diamondSeconds = clamp(config.getInt(
                "bedwars.generators.diamond-seconds", 30), 5, 300);
        emeraldSeconds = clamp(config.getInt(
                "bedwars.generators.emerald-seconds", 60), 5, 600);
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
        changed |= missing(config, "rejoin.window-seconds", 120);
        changed |= missing(config, "level.visual-bar", true);
        changed |= missing(config, "bedwars.world", "bedwars");
        changed |= missing(config, "bedwars.countdown-seconds", 10);
        changed |= missing(config, "bedwars.respawn-seconds", 5);
        changed |= missing(config, "bedwars.match-limit-minutes", 30);
        changed |= missing(config, "bedwars.bed-break-minutes", 20);
        changed |= missing(config, "bedwars.win-reward-cents", 1000);
        changed |= missing(config, "bedwars.bed-reward-cents", 250);
        changed |= missing(config,
                "bedwars.final-kill-reward-cents", 250);
        changed |= missing(config, "bedwars.win-level-xp", 50);
        changed |= missing(config,
                "bedwars.generators.iron-seconds", 2);
        changed |= missing(config,
                "bedwars.generators.gold-seconds", 8);
        changed |= missing(config,
                "bedwars.generators.diamond-seconds", 30);
        changed |= missing(config,
                "bedwars.generators.emerald-seconds", 60);
        changed |= missing(config, "duel.world", "duel");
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
     * Profile worlds claimed with the host: lobby, MacePvP, the
     * generated BedWars/duel worlds and every detected legacy arena
     * world, so the host session/gate covers the whole minigame.
     */
    public List<String> profileWorlds() {
        List<String> worlds = new ArrayList<>();
        for (String world : List.of(lobbyWorld, arenaWorld,
                bedwarsWorld, duelWorld))
            if (worlds.stream().noneMatch(world::equalsIgnoreCase))
                worlds.add(world);
        for (String world : arenaWorlds)
            if (worlds.stream().noneMatch(world::equalsIgnoreCase))
                worlds.add(world);
        return worlds;
    }

    public String bedwarsWorld() { return bedwarsWorld; }
    public String duelWorld() { return duelWorld; }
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
    /** Playable arenas: detected legacy/owner first, default last. */
    public List<ArenaDef> arenas() { return arenas; }
    public List<String> legacyDuelArenaIds() {
        return legacyDuelArenaIds;
    }
    public List<String> migrationNotes() {
        return List.copyOf(migrationNotes);
    }

    /** Server root (parent of plugins/), where world folders live. */
    File serverRoot() {
        File plugins = pluginsFolder();
        return plugins == null ? null : plugins.getParentFile();
    }

    boolean worldFolderExists(String worldName) {
        File root = serverRoot();
        return root != null && new File(new File(root, worldName),
                "level.dat").isFile();
    }

    /**
     * Marco 3 migration, once: back up every legacy file we adopt
     * from (originals untouched), detect BedWars arenas in the
     * master format (config + existing world), note honestly what
     * did not migrate, and always keep the generated default arena
     * as a playable fallback. Later boots only re-detect arenas.
     */
    private void migrateMarco3(FileConfiguration config) {
        migrationNotes.clear();
        boolean firstTime = !config.getBoolean(
                "migration.marco3-checked", false);
        List<File> legacyFiles = new ArrayList<>();
        List<ArenaDef> detected = new ArrayList<>();
        List<String> worlds = new ArrayList<>();
        for (File folder : legacyBedWarsFolders()) {
            File arenasFolder = new File(folder, "Arenas");
            File[] files = arenasFolder.isDirectory()
                    ? arenasFolder.listFiles((dir, name) ->
                            name.toLowerCase(Locale.ROOT)
                                    .endsWith(".yml"))
                    : null;
            if (files == null) continue;
            java.util.Arrays.sort(files);
            for (File file : files) {
                legacyFiles.add(file);
                String id = file.getName().substring(0,
                        file.getName().length() - 4);
                ArenaDef def = ArenaDef.parse(id, id,
                        YamlConfiguration.loadConfiguration(file));
                if (!def.playable()) {
                    migrationNotes.add("Arena " + id
                            + " incompleta (" + String.join(", ",
                                    def.issues())
                            + "); nao usada, arquivo intacto.");
                    continue;
                }
                if (!worldFolderExists(id)) {
                    migrationNotes.add("Arena " + id
                            + " tem config mas o mundo nao existe;"
                            + " nao usada (sem fingir partida),"
                            + " config intacta.");
                    continue;
                }
                detected.add(def);
                worlds.add(id);
                migrationNotes.add("Arena " + id + " (" + def.group()
                        + ", " + def.teams().size()
                        + " times) detectada e reaproveitada.");
            }
            File shop = new File(folder, "shop.yml");
            if (shop.isFile()) {
                legacyFiles.add(shop);
                migrationNotes.add("shop.yml antigo preservado no"
                        + " backup; precos customizados dele nao foram"
                        + " importados (loja usa o catalogo padrao"
                        + " documentado da extensao).");
            }
            File main = new File(folder, "config.yml");
            if (main.isFile()) legacyFiles.add(main);
            break;
        }
        // Owner arenas dropped in extensions/data/<id>/arenas/*.yml
        // (same master format; world = file name or `world:` key).
        File ownArenas = new File(context.dataFolder(), "arenas");
        File[] ownFiles = ownArenas.isDirectory()
                ? ownArenas.listFiles((dir, name) ->
                        name.toLowerCase(Locale.ROOT).endsWith(".yml"))
                : null;
        if (ownFiles != null) {
            java.util.Arrays.sort(ownFiles);
            for (File file : ownFiles) {
                String id = file.getName().substring(0,
                        file.getName().length() - 4);
                YamlConfiguration yaml =
                        YamlConfiguration.loadConfiguration(file);
                String world = text(yaml.getString("world"), id);
                ArenaDef def = ArenaDef.parse(id, world, yaml);
                if (def.playable() && worldFolderExists(world)) {
                    detected.add(def);
                    worlds.add(world);
                } else {
                    migrationNotes.add("Arena propria " + id
                            + " incompleta ou sem mundo; nao usada.");
                }
            }
        }
        for (File folder : legacyRochaFolders()) {
            File file = new File(folder, "config.yml");
            if (!file.isFile()) continue;
            legacyFiles.add(file);
            YamlConfiguration legacy =
                    YamlConfiguration.loadConfiguration(file);
            legacyDuelArenaIds = legacy.getStringList("duel.arenas");
            if (!legacyDuelArenaIds.isEmpty())
                migrationNotes.add("Arenas de duelo antigas "
                        + legacyDuelArenaIds
                        + " reaproveitadas no mundo " + arenaWorld + ".");
            File kits = new File(folder, "kits.yml");
            if (kits.isFile()) legacyFiles.add(kits);
            break;
        }
        String defaultWorld = text(config.getString("bedwars.world"),
                "bedwars");
        detected.add(ArenaDef.defaultArena(defaultWorld));
        arenas = List.copyOf(detected);
        arenaWorlds = List.copyOf(worlds);
        if (!firstTime) return;
        try {
            // Own config as it was before Marco 3 keys were added.
            File ownConfig = new File(context.dataFolder(),
                    "config.yml");
            List<File> toBackup = new ArrayList<>(legacyFiles);
            if (ownConfig.isFile()) toBackup.add(ownConfig);
            var result = MigrationBackup.backupOnce(
                    context.dataFolder(), "legacy-before-marco3",
                    toBackup);
            List<String> report = new ArrayList<>();
            report.add("Migracao Marco 3 (BedWars classico + duelo)");
            report.add("Backup em: " + result.folder().getPath()
                    + " (" + result.copied().size()
                    + " arquivos copiados; originais intactos)");
            report.addAll(migrationNotes);
            report.add("Stats/nivel: importados do SQLite antigo"
                    + " quando o driver e alcancavel (Marco 2);"
                    + " arquivo original nunca e alterado.");
            report.add("Mundos: nenhum mundo foi apagado ou"
                    + " convertido; arena faltante usa a arena"
                    + " padrao gerada no mundo " + defaultWorld + ".");
            MigrationBackup.writeReport(context.dataFolder(), report);
            for (String note : migrationNotes)
                context.logger().info("[migracao] " + note);
        } catch (Exception ex) {
            context.logger().warning("Backup da migracao Marco 3"
                    + " falhou (originais intactos): "
                    + ex.getMessage());
            return; // retry next boot; do not mark as checked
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
            # Mundos/config antigos (lobby2, arena MacePvP, kit salvo) sao
            # detectados e reaproveitados sozinhos na primeira vez.
            # Existing worlds/config (lobby2, MacePvP arena, saved kit)
            # are detected and reused automatically on first boot.

            lobby:
              # Mundo de entrada dos minigames / Minigames entry world
              world: lobby2
              # spawn: x/y/z/yaw/pitch (sem isto usa o spawn do mundo;
              # /minigames admin setlobby salva onde voce esta)
              # spawn: x/y/z/yaw/pitch (world spawn when absent;
              # /minigames admin setlobby saves where you stand)

            macepvp:
              # Mundo da arena FFA / FFA arena world
              world: minigames
              # Anunciar entrada no chat global / Announce joins globally
              announce-join: true
              # spawns: 1..14 com x/y/z/yaw/pitch (migrados do config
              # antigo; /minigames admin setspawn <n> salva o seu)
              # bounds: min-x/min-y/min-z/max-x/max-y/max-z da arena

            rewards:
              # Moeda do servidor por kill, em centavos (nunca credito)
              # Server money per kill, in cents (never credits)
              kill-coins-cents: 500
              # XP de nivel de minigame por kill / Minigame level XP per kill
              kill-level-xp: 10

            rejoin:
              # Janela para voltar apos desconectar na partida (segundos)
              # Window to return after disconnecting in a match (seconds)
              window-seconds: 120

            level:
              # Barra de nivel do minigame so visual (nao toca no XP real)
              # Visual-only minigame level bar (never touches real XP)
              visual-bar: true

            bedwars:
              # Mundo da arena padrao gerada (arenas antigas detectadas
              # em Arenas/*.yml + mundo existente sao reaproveitadas)
              # Generated default arena world (detected legacy arenas
              # in Arenas/*.yml with an existing world are reused)
              world: bedwars
              # Contagem na fila / Queue countdown (seconds)
              countdown-seconds: 10
              # Espera para renascer com cama / Respawn wait with bed
              respawn-seconds: 5
              # Limite da partida / Match limit (minutes)
              match-limit-minutes: 30
              # Camas quebram sozinhas depois de (0 = nunca)
              # Beds break on their own after (0 = never, minutes)
              bed-break-minutes: 20
              # Recompensas em moeda do servidor, centavos (nunca credito)
              # Server-money rewards, cents (never credits)
              win-reward-cents: 1000
              bed-reward-cents: 250
              final-kill-reward-cents: 250
              win-level-xp: 50
              generators:
                # Intervalo base de cada gerador / Base interval
                iron-seconds: 2
                gold-seconds: 8
                diamond-seconds: 30
                emerald-seconds: 60

            duel:
              # Mundo da arena de duelo padrao gerada
              # Generated default duel arena world
              world: duel
              # Convite expira em / Invite expires in (seconds)
              invite-expire-seconds: 30
              countdown-seconds: 3
              time-limit-seconds: 300
              win-reward-cents: 500
              win-level-xp: 25
            """;
}
