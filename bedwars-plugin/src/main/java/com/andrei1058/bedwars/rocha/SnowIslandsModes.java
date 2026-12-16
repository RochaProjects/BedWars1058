package com.andrei1058.bedwars.rocha;

import com.andrei1058.bedwars.BedWars;
import com.andrei1058.bedwars.api.configuration.ConfigPath;
import com.andrei1058.bedwars.api.server.ServerType;
import com.andrei1058.bedwars.maprestore.internal.InternalAdapter;
import com.andrei1058.bedwars.maprestore.internal.WorldStorage;
import org.apache.commons.io.FileUtils;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipFile;

public final class SnowIslandsModes {
    private static final String SOURCE = "snow_islands";
    private static final List<Variant> VARIANTS = List.of(
            new Variant("snow_islands_solo", "Solo", 1, "Solo"),
            new Variant("snow_islands_trios", "Trios", 3, "Trios")
    );

    private SnowIslandsModes() {
    }

    public static void prepare(JavaPlugin plugin) {
        if (BedWars.getServerType() == ServerType.BUNGEE) {
            return;
        }

        addTriosGroup();
        if (!(BedWars.getAPI().getRestoreAdapter() instanceof InternalAdapter)) {
            plugin.getLogger().warning("Ilhas Nevadas nao recebeu variantes de modo: "
                    + "o adaptador de mundos atual nao usa os snapshots internos.");
            return;
        }

        File dataFolder = BedWars.getBedWarsDataFolder();
        File arenaFolder = new File(dataFolder, "Arenas");
        File sourceConfig = new File(arenaFolder, SOURCE + ".yml");
        if (!sourceConfig.isFile()) {
            plugin.getLogger().warning("Variantes de modo de Ilhas Nevadas nao criadas: "
                    + "configuracao base ausente em " + sourceConfig.getPath());
            return;
        }

        YamlConfiguration base = YamlConfiguration.loadConfiguration(sourceConfig);
        File backupFolder = new File(dataFolder, "Cache");
        File sourceBackup = new File(backupFolder, SOURCE + ".zip");

        for (Variant variant : VARIANTS) {
            try {
                File variantConfig = new File(arenaFolder, variant.worldName + ".yml");
                if (variantConfig.isFile() && !isManagedVariant(variantConfig)) {
                    plugin.getLogger().warning("Configuracao de arena existente preservada: "
                            + variantConfig.getPath());
                    continue;
                }
                if (!ensureWorldSnapshot(sourceBackup, backupFolder, variant.worldName)) {
                    plugin.getLogger().warning("Variacao " + variant.worldName + " nao criada: "
                            + "snapshot do mapa Ilhas Nevadas indisponivel.");
                    continue;
                }
                ensureArenaConfig(plugin, arenaFolder, sourceConfig, base, variant);
            } catch (IOException ex) {
                plugin.getLogger().log(java.util.logging.Level.SEVERE,
                        "Falha ao preparar o modo " + variant.group + " para Ilhas Nevadas.", ex);
            }
        }
    }

    private static boolean isManagedVariant(File configFile) {
        YamlConfiguration config = YamlConfiguration.loadConfiguration(configFile);
        return config.getBoolean("rocha-mode-variant")
                && SOURCE.equalsIgnoreCase(config.getString("rocha-source-map", ""));
    }

    private static void addTriosGroup() {
        List<String> groups = new ArrayList<>(
                BedWars.config.getYml().getStringList(ConfigPath.GENERAL_CONFIGURATION_ARENA_GROUPS));
        if (groups.stream().noneMatch(group -> group.equalsIgnoreCase("Trios"))) {
            groups.add("Trios");
            BedWars.config.getYml().set(ConfigPath.GENERAL_CONFIGURATION_ARENA_GROUPS, groups);
            BedWars.config.save();
        }
    }

    private static boolean ensureWorldSnapshot(File sourceBackup, File backupFolder, String worldName)
            throws IOException {
        File targetBackup = new File(backupFolder, worldName + ".zip");
        if (targetBackup.isFile()) {
            return validArchive(targetBackup);
        }

        if (sourceBackup.isFile()) {
            if (!validArchive(sourceBackup)) {
                throw new IOException("Snapshot de origem invalido: " + sourceBackup.getPath());
            }
            Files.createDirectories(backupFolder.toPath());
            Files.copy(sourceBackup.toPath(), targetBackup.toPath());
            return true;
        }

        File sourceWorld = WorldStorage.getExistingWorldFolder(SOURCE);
        if (!WorldStorage.hasRegionFiles(sourceWorld)) {
            return false;
        }

        File targetWorld = WorldStorage.getWorldFolder(worldName);
        if (WorldStorage.hasRegionFiles(targetWorld)) {
            return true;
        }
        if (targetWorld.exists()) {
            throw new IOException("Pasta de mundo existente sem regioes; nao sera sobrescrita: "
                    + targetWorld.getPath());
        }

        FileUtils.copyDirectory(sourceWorld, targetWorld);
        return WorldStorage.hasRegionFiles(targetWorld);
    }

    private static boolean validArchive(File archive) {
        if (!archive.isFile() || archive.length() == 0L) {
            return false;
        }
        try (ZipFile zip = new ZipFile(archive)) {
            return zip.size() > 0;
        } catch (IOException ex) {
            return false;
        }
    }

    private static void ensureArenaConfig(JavaPlugin plugin, File arenaFolder, File sourceConfig,
                                          YamlConfiguration base, Variant variant) throws IOException {
        File configFile = new File(arenaFolder, variant.worldName + ".yml");
        YamlConfiguration config;
        if (configFile.isFile()) {
            config = YamlConfiguration.loadConfiguration(configFile);
            if (!config.getBoolean("rocha-mode-variant")
                    || !SOURCE.equalsIgnoreCase(config.getString("rocha-source-map", ""))) {
                plugin.getLogger().warning("Configuracao de arena existente preservada: "
                        + configFile.getPath());
                return;
            }
        } else {
            Files.copy(sourceConfig.toPath(), configFile.toPath());
            config = YamlConfiguration.loadConfiguration(configFile);
        }

        String baseName = base.getString("display-name", "Ilhas Nevadas");
        config.set("display-name", baseName + " - " + variant.displaySuffix);
        config.set("group", variant.group);
        config.set("maxInTeam", variant.maxInTeam);
        config.set("rocha-mode-variant", true);
        config.set("rocha-source-map", SOURCE);
        config.save(configFile);
    }

    private static final class Variant {
        private final String worldName;
        private final String group;
        private final int maxInTeam;
        private final String displaySuffix;

        private Variant(String worldName, String group, int maxInTeam, String displaySuffix) {
            this.worldName = worldName;
            this.group = group;
            this.maxInTeam = maxInTeam;
            this.displaySuffix = displaySuffix;
        }
    }
}
