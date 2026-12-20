package rocha.minigames;

import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.World;

import java.nio.file.Path;
import java.util.Locale;

/**
 * Dimension-aware world resolution. On Paper 26.1+ the profile
 * worlds are dimensions inside the main level
 * ({@code world/dimensions/minecraft/lobby2} etc.): the Bukkit
 * world carries the dimension key ({@code minecraft:lobby2})
 * whatever its legacy name is, and {@code getLevelDirectory()}
 * may point at a dimension folder instead of the level root.
 * Resolving only by {@code Bukkit.getWorld(name)} and joining
 * {@code dimensions/} onto an un-normalized level directory made
 * existing worlds/arenas invisible. Everything here keys on the
 * dimension id first, name second, and never fabricates a world.
 */
final class Worlds {
    private Worlds() {}

    /** Bare dimension path: "minecraft:lobby2" -> "lobby2". */
    static String pathOf(String raw) {
        if (raw == null) return "";
        String value = raw.trim().toLowerCase(Locale.ROOT);
        int colon = value.indexOf(':');
        return colon >= 0 ? value.substring(colon + 1) : value;
    }

    /** Full dimension id for a configured world name/id. */
    static String idOf(String raw) {
        if (raw == null) return "";
        String value = raw.trim().toLowerCase(Locale.ROOT);
        return value.contains(":") ? value : "minecraft:" + value;
    }

    /** True when this loaded world IS the configured dimension. */
    static boolean matches(World world, String raw) {
        if (world == null || raw == null || raw.isBlank())
            return false;
        String id = idOf(raw);
        try {
            if (world.key().asString().equalsIgnoreCase(id))
                return true;
        } catch (Throwable ignored) { /* older API */ }
        return world.getName().equalsIgnoreCase(pathOf(raw))
                || world.getName().equalsIgnoreCase(raw.trim());
    }

    /** Loaded world for a name/id, by dimension key first. */
    static World resolve(String raw) {
        if (raw == null || raw.isBlank()) return null;
        for (World world : Bukkit.getWorlds())
            if (matches(world, raw)) return world;
        try {
            NamespacedKey key = NamespacedKey.fromString(idOf(raw));
            if (key != null) {
                World world = Bukkit.getWorld(key);
                if (world != null) return world;
            }
        } catch (Throwable ignored) { /* older API */ }
        return Bukkit.getWorld(pathOf(raw));
    }

    /**
     * Level root (folder holding {@code dimensions/}) from any
     * path Paper hands out: the level root itself, or a dimension
     * folder ({@code <level>/dimensions/minecraft/overworld}).
     * Same normalization the Lite DimensionDetector applies.
     */
    static Path levelRootOf(Path path) {
        if (path == null) return null;
        Path normalized = path.toAbsolutePath().normalize();
        Path parent = normalized.getParent();
        Path grand = parent == null ? null : parent.getParent();
        if (grand != null && "dimensions".equals(
                String.valueOf(grand.getFileName())))
            return grand.getParent();
        return normalized;
    }

    /** Level root via the server, normalized; null on legacy. */
    static Path levelRoot() {
        try {
            Object raw = Bukkit.getServer().getClass()
                    .getMethod("getLevelDirectory")
                    .invoke(Bukkit.getServer());
            if (raw instanceof Path path) return levelRootOf(path);
        } catch (Throwable ignored) { /* legacy layout */ }
        return null;
    }
}
