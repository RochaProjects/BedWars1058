/*
 * BedWars1058 - A bed wars mini-game.
 * Copyright (C) 2021 Andrei Dascălu
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 * Contact e-mail: andrew.dascalu@gmail.com
 */

package com.andrei1058.bedwars.maprestore.internal;

import com.andrei1058.bedwars.BedWars;
import com.andrei1058.bedwars.api.arena.IArena;
import com.andrei1058.bedwars.api.configuration.ConfigPath;
import com.andrei1058.bedwars.api.server.ISetupSession;
import com.andrei1058.bedwars.api.server.RestoreAdapter;
import com.andrei1058.bedwars.api.server.ServerType;
import com.andrei1058.bedwars.arena.Arena;
import com.andrei1058.bedwars.arena.VoidChunkGenerator;
import com.andrei1058.bedwars.maprestore.internal.files.WorldZipper;
import org.apache.commons.io.FileUtils;
import org.bukkit.*;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Objects;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static com.andrei1058.bedwars.BedWars.config;
import static com.andrei1058.bedwars.BedWars.plugin;

@SuppressWarnings("CallToPrintStackTrace")
public class InternalAdapter extends RestoreAdapter {

    public static File backupFolder = new File(BedWars.getBedWarsDataFolder(), "Cache");
    public InternalAdapter(Plugin plugin) {
        super(plugin);
    }

    /** Restores a cached world for the configured lobby before players join. */
    public static void restoreWorldBackup(File backup, String worldName) throws IOException {
        new InternalAdapter(BedWars.plugin).installWorldBackup(backup, worldName);
    }

    @Override
    public void onEnable(IArena a) {
        Bukkit.getScheduler().runTask(getOwner(), () -> {
            if (Bukkit.getWorld(a.getWorldName()) != null) {
                Bukkit.getScheduler().runTask(getOwner(), () -> {
                    World w = Bukkit.getWorld(a.getWorldName());
                    a.init(w);
                });
                return;
            }
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                File bf = new File(backupFolder, a.getArenaName() + ".zip");
                File source = WorldStorage.getExistingWorldFolder(a.getWorldName());
                if (!bf.exists() && source.exists()) {
                    new WorldZipper(a.getArenaName(), true);
                }

                if (bf.isFile()) {
                    try {
                        installWorldBackup(bf, a.getWorldName());
                    } catch (IOException e) {
                        throw new IllegalStateException("Could not restore BedWars arena world " + a.getWorldName(), e);
                    }
                }

                Bukkit.getScheduler().runTask(plugin, () -> {
                    WorldCreator wc = new WorldCreator(a.getWorldName());
                    wc.generateStructures(false);
                    wc.generator(new VoidChunkGenerator());
                    World w = Bukkit.createWorld(wc);
                    if (w == null){
                        throw new IllegalStateException("World should be null");
                    }
                    w.setKeepSpawnInMemory(true);
                    w.setAutoSave(false);
                });
            });
        });
    }

    @Override
    public void onRestart(IArena a) {
        Bukkit.getScheduler().runTask(getOwner(), () -> {
            if (BedWars.getServerType() == ServerType.BUNGEE) {
                if (Arena.getGamesBeforeRestart() == 0) {
                    if (Arena.getArenas().isEmpty()) {
                        plugin.getLogger().info("Dispatching command: " + config.getString(ConfigPath.GENERAL_CONFIGURATION_BUNGEE_OPTION_RESTART_CMD));
                        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), config.getString(ConfigPath.GENERAL_CONFIGURATION_BUNGEE_OPTION_RESTART_CMD));
                    }
                } else {
                    if (Arena.getGamesBeforeRestart() != -1) {
                        Arena.setGamesBeforeRestart(Arena.getGamesBeforeRestart() - 1);
                    }
                    Bukkit.unloadWorld(a.getWorldName(), false);
                    if (Arena.canAutoScale(a.getArenaName())) {
                        Bukkit.getScheduler().runTaskLater(plugin, () -> new Arena(a.getArenaName(), null), 80L);
                    }
                }
            } else {
                Bukkit.unloadWorld(a.getWorldName(), false);
                Bukkit.getScheduler().runTaskLater(plugin, () -> new Arena(a.getArenaName(), null), 80L);
            }
            if (!a.getWorldName().equals(a.getArenaName())) {
                deleteWorld(a.getWorldName());
            }
        });
    }

    @Override
    public void onDisable(IArena a) {
        if(BedWars.isShuttingDown()) {
            Bukkit.unloadWorld(a.getWorldName(), false);
            return;
        }
        Bukkit.getScheduler().runTask(getOwner(), () -> Bukkit.unloadWorld(a.getWorldName(), false));
    }

    @Override
    public void onSetupSessionStart(ISetupSession s) {
        Bukkit.getScheduler().runTaskAsynchronously(getOwner(), () -> {
            File bf = new File(backupFolder, s.getWorldName() + ".zip");
            if (!bf.exists() && WorldStorage.getExistingWorldFolder(s.getWorldName()).exists()) {
                new WorldZipper(s.getWorldName(), true);
            }
            if (bf.isFile()) {
                try {
                    installWorldBackup(bf, s.getWorldName());
                } catch (IOException e) {
                    getOwner().getLogger().severe("Could not restore setup world " + s.getWorldName() + ": " + e.getMessage());
                    s.close();
                    return;
                }
            }
            WorldCreator wc = new WorldCreator(s.getWorldName());
            wc.generator(new VoidChunkGenerator());
            wc.generateStructures(false);
            Bukkit.getScheduler().runTask(getOwner(), () -> {
                try {
                    boolean hasMap = WorldStorage.hasRegionFiles(WorldStorage.getWorldFolder(s.getWorldName()))
                            || WorldStorage.hasRegionFiles(WorldStorage.getLegacyWorldFolder(s.getWorldName()));
                    if (hasMap) {
                        s.getPlayer().sendMessage(ChatColor.GREEN + "Loading " + s.getWorldName() + " from Bukkit worlds container.");
                        if (!WorldStorage.usesDimensionStorage()) deleteWorldTrash(s.getWorldName());
                        World existing = Bukkit.getWorld(s.getWorldName());
                        World w = existing != null ? existing : Bukkit.createWorld(wc);
                        if (w == null) {
                            s.getPlayer().sendMessage(ChatColor.RED + "Nao foi possivel carregar o mundo " + s.getWorldName() + ".");
                            s.close();
                            return;
                        }
                        w.setKeepSpawnInMemory(true);
                    } else {
                        try {
                            s.getPlayer().sendMessage(ChatColor.GREEN + "Creating a new void map: " + s.getWorldName());
                            World w = Bukkit.createWorld(wc);
                            if (w == null) {
                                s.close();
                                return;
                            }
                            w.setKeepSpawnInMemory(true);
                            Bukkit.getScheduler().runTaskLater(plugin, s::teleportPlayer, 20L);
                        } catch (Exception ex){
                            ex.printStackTrace();
                            s.close();
                        }
                        return;
                    }
                } catch (Exception ex) {
                    ex.printStackTrace();
                    s.close();
                    return;
                }
                Bukkit.getScheduler().runTaskLater(plugin, s::teleportPlayer, 20L);
            });
        });
    }

    @Override
    public void onSetupSessionClose(ISetupSession s) {
        Bukkit.getScheduler().runTask(getOwner(), () -> {
            Bukkit.getWorld(s.getWorldName()).save();
            Bukkit.unloadWorld(s.getWorldName(), true);
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> new WorldZipper(s.getWorldName(), true));
        });
    }

    @Override
    public boolean isWorld(String name) {
        return WorldStorage.hasRegionFiles(WorldStorage.getWorldFolder(name))
                || WorldStorage.hasRegionFiles(WorldStorage.getLegacyWorldFolder(name))
                || hasValidBackup(name);
    }

    private boolean hasValidBackup(String name) {
        if (backupFolder == null) return false;
        File backup = new File(backupFolder, name + ".zip");
        if (!backup.isFile() || backup.length() == 0L) return false;
        try (ZipFile zip = new ZipFile(backup)) {
            return zip.size() > 0;
        } catch (IOException ex) {
            plugin.getLogger().warning("Cache de mundo invalido para " + name + ": " + ex.getMessage());
            return false;
        }
    }

    @Override
    public void deleteWorld(String name) {
        Bukkit.getScheduler().runTaskAsynchronously(getOwner(), () -> {
            try {
                FileUtils.deleteDirectory(WorldStorage.getWorldFolder(name));
                File legacy = WorldStorage.getLegacyWorldFolder(name);
                if (!legacy.equals(WorldStorage.getWorldFolder(name))) FileUtils.deleteDirectory(legacy);
            } catch (IOException e) {
                e.printStackTrace();
            }
        });
    }

    @Override
    public void cloneArena(String name1, String name2) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                File source = WorldStorage.getExistingWorldFolder(name1);
                File destination = WorldStorage.getWorldFolder(name2);
                FileUtils.deleteDirectory(destination);
                FileUtils.copyDirectory(source, destination);
                if (!WorldStorage.usesDimensionStorage()) deleteWorldTrash(name2);
            } catch (IOException e) {
                e.printStackTrace();
            }
        });
    }

    @Override
    public List<String> getWorldsList() {
        List<String> worlds = WorldStorage.listWorldNames();
        worlds.removeIf(name -> name.startsWith("bw_temp"));
        return worlds;
    }

    @Override
    public void convertWorlds() {
        File dir = new File(BedWars.getBedWarsDataFolder(), "/Arenas");
        if (dir.exists()) {
            List<File> files = new ArrayList<>();
            File[] fls = dir.listFiles();
            for (File fl : Objects.requireNonNull(fls)) {
                if (fl.isFile()) {
                    if (fl.getName().contains(".yml")) {
                        files.add(fl);
                    }
                }
            }

            // lowerCase arena names - new 1.14 standard
            File newName;

            List<File> toRemove = new ArrayList<>(), toAdd = new ArrayList<>();
            for (File file : files) {
                if (!file.getName().equals(file.getName().toLowerCase())) {
                    newName = new File(dir.getPath() + "/" + file.getName().toLowerCase());
                    if (!file.renameTo(newName)) {
                        toRemove.add(file);
                        BedWars.plugin.getLogger().severe("Could not rename " + file.getName() + " to " + file.getName().toLowerCase() + "! Please do it manually!");
                    } else {
                        toAdd.add(newName);
                        toRemove.add(file);
                    }
                    String oldWorldName = file.getName().replace(".yml", "");
                    String newWorldName = oldWorldName.toLowerCase();
                    File oldWorldFolder = WorldStorage.getExistingWorldFolder(oldWorldName);
                    File newWorldFolder = WorldStorage.getWorldFolder(newWorldName);
                    if (oldWorldFolder.exists() && !oldWorldFolder.equals(newWorldFolder)) {
                        try {
                            if (newWorldFolder.exists()) {
                                throw new IOException("Target world folder already exists: " + newWorldFolder);
                            }
                            FileUtils.moveDirectory(oldWorldFolder, newWorldFolder);
                        } catch (IOException e) {
                            BedWars.plugin.getLogger().severe("Could not move " + oldWorldFolder + " to " + newWorldFolder + ": " + e.getMessage());
                            return;
                        }
                    }
                }
            }

            for (File f : toRemove) {
                files.remove(f);
            }

            files.addAll(toAdd);
        }
        Bukkit.getScheduler().runTaskAsynchronously(getOwner(), () -> {
            for (String worldName : WorldStorage.listWorldNames()) {
                if (worldName.contains("bw_temp_")) deleteWorld(worldName);
            }
        });
    }

    @Override
    public String getDisplayName() {
        return "Internal Restore Adapter";
    }

    private void deleteWorldTrash(String world) {
        for (File f : new File[]{new File(Bukkit.getWorldContainer(), world + "/level.dat"),
                new File(Bukkit.getWorldContainer(), world + "/level.dat_mcr"),
                new File(Bukkit.getWorldContainer(), world + "/level.dat_old"),
                new File(Bukkit.getWorldContainer(), world + "/session.lock"),
                new File(Bukkit.getWorldContainer(), world + "/uid.dat")}) {
            if (f.exists()) {
                if (!f.delete()) {
                    getOwner().getLogger().warning("Could not delete: " + f.getPath());
                    getOwner().getLogger().warning("This may cause issues!");
                }
            }
        }
    }

    /** Restores cached worlds to the storage layout used by the running server. */
    private void installWorldBackup(File backup, String worldName) throws IOException {
        File legacyFolder = WorldStorage.getLegacyWorldFolder(worldName);
        if (!WorldStorage.usesDimensionStorage()) {
            FileUtils.deleteDirectory(legacyFolder);
            extractWorldArchive(backup, legacyFolder, false);
            deleteWorldTrash(worldName);
            return;
        }

        File dimensionFolder = WorldStorage.getWorldFolder(worldName);
        FileUtils.deleteDirectory(dimensionFolder);
        FileUtils.deleteDirectory(legacyFolder);
        extractWorldArchive(backup, dimensionFolder, true);
    }

    private void extractWorldArchive(File archive, File destination, boolean dimensionFolder) throws IOException {
        Path root = destination.toPath().toAbsolutePath().normalize();
        Files.createDirectories(root);
        try (ZipFile zip = new ZipFile(archive)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String entryName = entry.getName().replace('\\', '/');
                if (isPlayerDataPath(entryName) || isSessionLockPath(entryName)
                        || dimensionFolder && isLegacyWorldMetadataPath(entryName)) {
                    continue;
                }

                Path output = root.resolve(entryName).normalize();
                if (!output.startsWith(root)) {
                    throw new IOException("Unsafe path in BedWars world backup: " + entryName);
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(output);
                    continue;
                }
                Files.createDirectories(output.getParent());
                try (java.io.InputStream input = zip.getInputStream(entry)) {
                    Files.copy(input, output, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private boolean isSessionLockPath(String path) {
        return "session.lock".equals(path) || path.endsWith("/session.lock");
    }

    private boolean isLegacyWorldMetadataPath(String path) {
        return "level.dat".equals(path) || "level.dat_old".equals(path)
                || "level.dat_mcr".equals(path) || "uid.dat".equals(path);
    }

    private boolean isPlayerDataPath(String path) {
        String first = path;
        int slash = path.indexOf('/');
        if (slash >= 0) first = path.substring(0, slash);
        return "playerdata".equalsIgnoreCase(first) || "players".equalsIgnoreCase(first)
                || "advancements".equalsIgnoreCase(first) || "stats".equalsIgnoreCase(first);
    }
}
