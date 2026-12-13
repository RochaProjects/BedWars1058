/*
 * BedWars1058 - A bed wars mini-game.
 * Copyright (C) 2021 Andrei Dascălu
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.andrei1058.bedwars.maprestore.internal;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.WorldCreator;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Resolves Bukkit worlds to their on-disk paths across legacy and Paper 26.1+ layouts. */
public final class WorldStorage {

    private WorldStorage() {
    }

    public static boolean usesDimensionStorage() {
        try {
            Bukkit.getServer().getClass().getMethod("getLevelDirectory");
            return true;
        } catch (NoSuchMethodException ignored) {
            return false;
        }
    }

    /** Returns the dimension directory used by Paper 26.1+, or the legacy world folder. */
    public static File getWorldFolder(String worldName) {
        if (!usesDimensionStorage()) {
            return getLegacyWorldFolder(worldName);
        }

        World loaded = Bukkit.getWorld(worldName);
        if (loaded != null) {
            try {
                Method getWorldFolder = loaded.getClass().getMethod("getWorldFolder");
                return (File) getWorldFolder.invoke(loaded);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Paper did not expose the folder for loaded world " + worldName, e);
            }
        }

        try {
            Object rawLevelDirectory = Bukkit.getServer().getClass().getMethod("getLevelDirectory").invoke(Bukkit.getServer());
            if (!(rawLevelDirectory instanceof Path)) {
                throw new IllegalStateException("Paper getLevelDirectory() did not return a Path");
            }

            WorldCreator creator = new WorldCreator(worldName);
            Object key = creator.getClass().getMethod("key").invoke(creator);
            String namespace = (String) key.getClass().getMethod("getNamespace").invoke(key);
            String value = (String) key.getClass().getMethod("getKey").invoke(key);

            return ((Path) rawLevelDirectory).resolve("dimensions").resolve(namespace).resolve(value).toFile();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Could not resolve Paper 26.1+ dimension folder for " + worldName, e);
        }
    }

    /** The pre-26.1 world location, also used by Paper's automatic legacy importer. */
    public static File getLegacyWorldFolder(String worldName) {
        return new File(Bukkit.getWorldContainer(), worldName);
    }

    /** Returns an existing loaded, modern, or legacy world directory for snapshotting. */
    public static File getExistingWorldFolder(String worldName) {
        World loaded = Bukkit.getWorld(worldName);
        if (loaded != null && usesDimensionStorage()) {
            return getWorldFolder(worldName);
        }

        File modern = getWorldFolder(worldName);
        if (hasRegionFiles(modern)) {
            return modern;
        }

        File legacy = getLegacyWorldFolder(worldName);
        if (hasRegionFiles(legacy) || new File(legacy, "level.dat").isFile()) {
            return legacy;
        }
        return modern;
    }

    public static File getDimensionsDirectory() {
        if (!usesDimensionStorage()) {
            return null;
        }
        try {
            Object rawLevelDirectory = Bukkit.getServer().getClass().getMethod("getLevelDirectory").invoke(Bukkit.getServer());
            if (!(rawLevelDirectory instanceof Path)) {
                throw new IllegalStateException("Paper getLevelDirectory() did not return a Path");
            }
            return ((Path) rawLevelDirectory).resolve("dimensions").toFile();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Could not resolve Paper dimensions directory", e);
        }
    }

    public static boolean hasRegionFiles(File worldFolder) {
        File regionFolder = new File(worldFolder, "region");
        File[] files = regionFolder.listFiles((directory, name) -> name.endsWith(".mca"));
        return files != null && files.length > 0;
    }

    /** Lists dimension folders containing block chunks, excluding vanilla dimensions. */
    public static List<String> listWorldNames() {
        List<String> names = new ArrayList<>();
        if (usesDimensionStorage()) {
            File[] namespaces = getDimensionsDirectory().listFiles(File::isDirectory);
            if (namespaces == null) return names;
            for (File namespace : namespaces) {
                File[] dimensions = namespace.listFiles(File::isDirectory);
                if (dimensions == null) continue;
                for (File dimension : dimensions) {
                    if ("overworld".equals(dimension.getName()) || "the_nether".equals(dimension.getName()) || "the_end".equals(dimension.getName())) {
                        continue;
                    }
                    if (hasRegionFiles(dimension)) names.add(dimension.getName());
                }
            }
            return names;
        }

        File[] legacyWorlds = Bukkit.getWorldContainer().listFiles(File::isDirectory);
        if (legacyWorlds == null) return names;
        for (File legacyWorld : legacyWorlds) {
            if (hasRegionFiles(legacyWorld)) names.add(legacyWorld.getName());
        }
        return names;
    }
}
