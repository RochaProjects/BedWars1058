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

package com.andrei1058.bedwars.listeners.joinhandler;

import com.andrei1058.bedwars.BedWars;
import com.andrei1058.bedwars.arena.Arena;
import com.andrei1058.bedwars.arena.ReJoin;
import com.andrei1058.bedwars.api.arena.GameState;
import com.andrei1058.bedwars.api.arena.IArena;
import com.andrei1058.bedwars.sidebar.SidebarService;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;

import static com.andrei1058.bedwars.BedWars.*;

public class JoinListenerMultiArena implements Listener {

    @EventHandler(priority = EventPriority.HIGH)
    public void onJoin(PlayerJoinEvent e) {
        final Player p = e.getPlayer();
        boolean inBedWarsWorld = isBedWarsLobby(p) || Arena.isInArena(p);
        ReJoin reJoin = ReJoin.getPlayer(p);
        boolean canRejoin = reJoin != null && reJoin.canReJoin();
        if (!inBedWarsWorld && !canRejoin) return;

        if (inBedWarsWorld) {
            e.setJoinMessage(null);
            JoinHandlerCommon.displayCustomerDetails(p);
        }

        // Show commands if player is op and there is no set arenas
        if (inBedWarsWorld && p.isOp()) {
            if (Arena.getArenas().isEmpty()) {
                p.performCommand(mainCmd);
            }
        }

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) return;
            // Hide new player to players and spectators, and vice versa
            // Players from lobby will remain visible
            for (Player online : Bukkit.getOnlinePlayers()){
                if (Arena.isInArena(online)) {
                    BedWars.nms.spigotHidePlayer(online, p);
                    BedWars.nms.spigotHidePlayer(p, online);
                } else {
                    BedWars.nms.spigotShowPlayer(online, p);
                    BedWars.nms.spigotShowPlayer(p, online);
                }
            }

            // To prevent invisibility issues handle ReJoin after sending invisibility packets
            if (reJoin != null) {
                if (reJoin.canReJoin()) {
                    reJoin.reJoin(p);
                    return;
                }
                reJoin.destroy(false);
            }
            if (isBedWarsLobby(p) && !Arena.isInArena(p)) Arena.sendLobbyCommandItems(p);
        }, 14L);

        if (canRejoin || !inBedWarsWorld || Arena.isInArena(p)) return;
        SidebarService.getInstance().giveSidebar(p, null, true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        if (isBedWarsLobby(player)) {
            SidebarService.getInstance().giveSidebar(player, null, true);
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline() && isBedWarsLobby(player) && !Arena.isInArena(player)) {
                    Arena.sendLobbyCommandItems(player);
                }
            }, 1L);
        } else if (isBedWarsWorld(event.getFrom()) && !isBedWarsWorld(player.getWorld())) {
            SidebarService sidebarService = SidebarService.getInstance();
            if (sidebarService != null) {
                sidebarService.removePlayerTabs(player);
                sidebarService.remove(player);
            }
        } else if (isBedWarsWorld(player.getWorld())) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!player.isOnline()) return;
                IArena arena = Arena.getArenaByPlayer(player);
                if (arena == null || arena.isSpectator(player)) return;
                if (arena.getStatus() != GameState.waiting && arena.getStatus() != GameState.starting) return;
                if (!(arena instanceof Arena)) return;
                ((Arena) arena).sendPreGameCommandItems(player);
            }, 1L);
        }
    }

    private boolean isBedWarsLobby(Player player) {
        String lobbyWorld = config.getLobbyWorldName();
        return lobbyWorld != null && !lobbyWorld.isBlank()
                && lobbyWorld.equalsIgnoreCase(player.getWorld().getName());
    }

    private boolean isBedWarsWorld(World world) {
        if (world == null) return false;
        String lobbyWorld = config.getLobbyWorldName();
        if (lobbyWorld != null && !lobbyWorld.isBlank()
                && lobbyWorld.equalsIgnoreCase(world.getName())) return true;
        return BedWars.getAPI().getArenaUtil().getArenas().stream()
                .anyMatch(arena -> arena.getWorldName() != null
                        && arena.getWorldName().equalsIgnoreCase(world.getName()));
    }
}

