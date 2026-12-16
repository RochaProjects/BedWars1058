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

package com.andrei1058.bedwars.listeners;

import com.andrei1058.bedwars.api.arena.GameState;
import com.andrei1058.bedwars.api.arena.IArena;
import com.andrei1058.bedwars.api.configuration.ConfigPath;
import com.andrei1058.bedwars.api.server.ServerType;
import com.andrei1058.bedwars.arena.Arena;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.weather.WeatherChangeEvent;
import org.bukkit.event.world.WorldLoadEvent;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import static com.andrei1058.bedwars.BedWars.*;

public class HungerWeatherSpawn implements Listener {

    private final boolean hungerWaiting;
    private final boolean hungerIngame;

    public HungerWeatherSpawn() {
        hungerWaiting = config.getYml().getBoolean(ConfigPath.GENERAL_CONFIGURATION_HUNGER_WAITING);
        hungerIngame = config.getYml().getBoolean(ConfigPath.GENERAL_CONFIGURATION_HUNGER_INGAME);
        Bukkit.getScheduler().runTask(plugin,
                () -> applyLobbyWorldRules(Bukkit.getWorld(getLobbyWorld())));
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        applyLobbyWorldRules(event.getWorld());
    }

    private void applyLobbyWorldRules(World world) {
        if (world == null || getServerType() != ServerType.MULTIARENA
                || !world.getName().equalsIgnoreCase(getLobbyWorld())) {
            return;
        }
        boolean disableMobSpawning = config.getYml().getBoolean(ConfigPath.LOBBY_DISABLE_MOB_SPAWNING, true);
        boolean disableDaylightCycle = config.getYml().getBoolean(ConfigPath.LOBBY_DISABLE_DAYLIGHT_CYCLE, true);
        boolean disableFireTick = config.getYml().getBoolean(ConfigPath.LOBBY_DISABLE_FIRE_TICK, true);
        boolean disableRandomTicks = config.getYml().getBoolean(ConfigPath.LOBBY_DISABLE_RANDOM_TICKS, true);
        boolean mobRuleSet = setGameRule(world, "DO_MOB_SPAWNING",
                "doMobSpawning", !disableMobSpawning);
        boolean daylightRuleSet = setGameRule(world, "DO_DAYLIGHT_CYCLE",
                "doDaylightCycle", !disableDaylightCycle);
        boolean fireRuleSet = setGameRule(world, "DO_FIRE_TICK",
                "doFireTick", !disableFireTick);
        boolean randomTickRuleSet = setGameRule(world, "RANDOM_TICK_SPEED",
                "randomTickSpeed", disableRandomTicks ? 0 : 3);
        if (disableDaylightCycle) {
            world.setTime(1000L);
        }
        if (!mobRuleSet || !daylightRuleSet || !fireRuleSet || !randomTickRuleSet) {
            plugin.getLogger().warning("Nao foi possivel aplicar todas as regras do lobby BedWars em "
                    + world.getName() + ": mob-spawning=" + mobRuleSet
                    + ", daylight-cycle=" + daylightRuleSet
                    + ", fire-tick=" + fireRuleSet
                    + ", random-ticks=" + randomTickRuleSet + ".");
        } else {
            plugin.getLogger().info("Regras do lobby BedWars em " + world.getName()
                    + ": mob-spawning=" + !disableMobSpawning
                    + ", daylight-cycle=" + !disableDaylightCycle
                    + ", fire-tick=" + !disableFireTick
                    + ", random-ticks=" + (disableRandomTicks ? 0 : 3) + ".");
        }
    }

    private boolean setGameRule(World world, String ruleConstant, String legacyName, Object value) {
        try {
            Class<?> gameRuleType = Class.forName("org.bukkit.GameRule", false, World.class.getClassLoader());
            Object gameRule = gameRuleType.getField(ruleConstant).get(null);
            Method setter = World.class.getMethod("setGameRule", gameRuleType, Object.class);
            if (Boolean.TRUE.equals(setter.invoke(world, gameRule, value))) {
                return true;
            }
        } catch (ClassNotFoundException | NoSuchFieldException | NoSuchMethodException ex) {
            return world.setGameRuleValue(legacyName, String.valueOf(value));
        } catch (IllegalAccessException | InvocationTargetException ex) {
            plugin.getLogger().warning("Falha ao configurar " + legacyName + " no lobby BedWars: "
                    + ex.getMessage());
            return false;
        }
        return world.setGameRuleValue(legacyName, String.valueOf(value));
    }

    @EventHandler
    public void onFoodChange(FoodLevelChangeEvent e) {
        if(e.isCancelled()) return;
        Player player = (Player) e.getEntity();
        IArena arena = Arena.getArenaByPlayer(player);

        // Dont cancel hunger for shared mode outside of arena
        if(arena == null && getServerType() == ServerType.SHARED) return;

        // Cancel hunger in MULTIARENA lobby only; other worlds keep vanilla hunger.
        if(arena == null) {
            if (getServerType() == ServerType.BUNGEE
                    || (getServerType() == ServerType.MULTIARENA
                        && player.getWorld().getName().equalsIgnoreCase(getLobbyWorld()))) {
                e.setCancelled(true);
            }
            return;
        }

        // Cancel hunger for spectators
        if(arena.isSpectator(player)) {
            e.setCancelled(true);
            return;
        }

        switch(arena.getStatus()) {
            case waiting:
            case starting:
            case restarting:
                e.setCancelled(!hungerWaiting);
                break;
            case playing:
                e.setCancelled(!hungerIngame);
                break;
        }
    }

    @EventHandler
    public void onWeatherChange(WeatherChangeEvent e) {
        if (e.toWeatherState()) {
            if (getServerType() == ServerType.SHARED) {
                if (Arena.getArenaByIdentifier(e.getWorld().getName()) != null) {
                    e.setCancelled(true);
                }
            } else if (getServerType() == ServerType.BUNGEE) {
                e.setCancelled(true);
            } else {
                // MULTIARENA: block rain only in the lobby and arena worlds.
                String worldName = e.getWorld().getName();
                if (worldName.equalsIgnoreCase(getLobbyWorld())
                        || Arena.getArenaByIdentifier(worldName) != null) {
                    e.setCancelled(true);
                }
            }
        }
    }

    @EventHandler
    //Used to prevent creature spawn
    public void onCreatureSpawn(CreatureSpawnEvent e) {
        if (e.getSpawnReason() != CreatureSpawnEvent.SpawnReason.CUSTOM) {
            if (getServerType() != ServerType.BUNGEE) {
                if ((getServerType() == ServerType.MULTIARENA
                        && e.getEntity().getWorld().getName().equalsIgnoreCase(getLobbyWorld()))
                        || Arena.getArenaByIdentifier(e.getEntity().getWorld().getName()) != null) {
                    e.setCancelled(true);
                }
            } else {
                e.setCancelled(true);
            }
        }
    }

    @EventHandler
    public void onDrink(PlayerItemConsumeEvent e) {
        IArena a = Arena.getArenaByPlayer(e.getPlayer());
        if (a == null) return;
        /* remove empty bottle */
        switch (e.getItem().getType()) {
            case GLASS_BOTTLE:
                nms.minusAmount(e.getPlayer(), e.getItem(), 1);
                break;
            case MILK_BUCKET:
                e.setCancelled(true);
                nms.minusAmount(e.getPlayer(), e.getItem(), 1);
                int task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    Arena.magicMilk.remove(e.getPlayer().getUniqueId());
                    debug("PlayerItemConsumeEvent player " + e.getPlayer() + " was removed from magicMilk");
                }, 20 * 30L).getTaskId();
                Arena.magicMilk.put(e.getPlayer().getUniqueId(), task);
                break;
        }
    }

    @EventHandler
    //Prevent item spawning, issue #60
    public void onItemSpawn(ItemSpawnEvent e) {
        Location l = e.getEntity().getLocation();
        IArena a = Arena.getArenaByIdentifier(l.getWorld().getName());
        if (a == null) return;
        if (a.getStatus() != GameState.playing) {
            e.setCancelled(true);
        }
    }
}
