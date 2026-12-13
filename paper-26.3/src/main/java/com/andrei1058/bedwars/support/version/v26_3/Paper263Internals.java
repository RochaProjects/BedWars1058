package com.andrei1058.bedwars.support.version.v26_3;

import net.minecraft.server.level.ServerLevel;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.craftbukkit.CraftWorld;

/** Small Paper 26.3 bridge. Core BedWars integration is migrated in follow-up slices. */
public final class Paper263Internals {

    private Paper263Internals() {
    }

    public static boolean supports(Server server) {
        return "26.3".equals(server.getMinecraftVersion());
    }

    public static ServerLevel getHandle(World world) {
        return ((CraftWorld) world).getHandle();
    }
}
