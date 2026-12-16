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

package com.andrei1058.bedwars.upgrades.menu;

import com.andrei1058.bedwars.BedWars;
import com.andrei1058.bedwars.api.arena.IArena;
import com.andrei1058.bedwars.api.arena.team.ITeam;
import com.andrei1058.bedwars.api.configuration.ConfigPath;
import com.andrei1058.bedwars.api.events.upgrades.UpgradeBuyEvent;
import com.andrei1058.bedwars.api.language.Language;
import com.andrei1058.bedwars.api.language.Messages;
import com.andrei1058.bedwars.api.upgrades.MenuContent;
import com.andrei1058.bedwars.api.upgrades.TeamUpgrade;
import com.andrei1058.bedwars.api.upgrades.UpgradeAction;
import com.andrei1058.bedwars.arena.Arena;
import com.andrei1058.bedwars.configuration.Sounds;
import com.andrei1058.bedwars.upgrades.UpgradesManager;
import com.google.common.collect.ImmutableMap;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.*;

public class MenuUpgrade implements MenuContent, TeamUpgrade {

    private String name;
    private List<UpgradeTier> tiers = new LinkedList<>();

    /**
     * Create a new upgrade element.
     *
     * @param name identifier.
     */
    public MenuUpgrade(String name) {
        this.name = name;
    }

    @Override
    public ItemStack getDisplayItem(Player player, ITeam team) {
        if (tiers.isEmpty()) return new ItemStack(Material.BEDROCK);

        int tier = -1;
        if (team.getTeamUpgradeTiers().containsKey(getName())) {
            tier = team.getTeamUpgradeTiers().get(getName());
        }

        boolean highest = getTiers().size() == tier + 1 && team.getTeamUpgradeTiers().containsKey(getName());
        if (!highest) tier += 1;
        UpgradeTier ut = getTiers().get(tier);
        boolean afford = UpgradesManager.getMoney(player, ut.getCurrency()) >= ut.getCost();

        ItemStack i = new ItemStack(tiers.get(tier).getDisplayItem());
        ItemMeta im = i.getItemMeta();
        if (im == null) return i;
        String color;
        if (!highest){
            if (afford){
                color = Language.getMsg(player, Messages.FORMAT_UPGRADE_COLOR_CAN_AFFORD);
            } else {
                color = Language.getMsg(player, Messages.FORMAT_UPGRADE_COLOR_CANT_AFFORD);
            }
        } else {
            color = Language.getMsg(player, Messages.FORMAT_UPGRADE_COLOR_UNLOCKED);
        }

        im.setDisplayName(Language.getMsg(player, Messages.UPGRADES_UPGRADE_TIER_ITEM_NAME.replace("{name}", this.getName().replace("upgrade-", "")).replace("{tier}", ut.getName())).replace("{color}", color));

        List<String> lore = new ArrayList<>();
        String currencyMsg = UpgradesManager.getCurrencyMsg(player, ut);
        for (String s : Language.getList(player, Messages.UPGRADES_UPGRADE_TIER_ITEM_LORE.replace("{name}", this.getName().replace("upgrade-", "")))){
            if (s.contains("{tier_")){
                // Get tier number from placeholder
                String result = s.replaceAll(".*_([0-9]+)_.*", "$1");

                String tierColor = Messages.FORMAT_UPGRADE_TIER_LOCKED;
                if (Integer.valueOf(result)-1 <= team.getTeamUpgradeTiers().getOrDefault(getName(), -1)) {
                    tierColor = Messages.FORMAT_UPGRADE_TIER_UNLOCKED;
                }

                //get current tier. Note: placeholder number doesnt match array index.
                UpgradeTier upgradeTier = tiers.get(Integer.valueOf(result)-1);

                lore.add(s.replace("{tier_" + result + "_cost}", String.valueOf(upgradeTier.getCost()))
                        .replace("{tier_" + result + "_currency}", currencyMsg)
                        .replace("{tier_" + result + "_color}", Language.getMsg(player, tierColor)));

            } else {
                lore.add(s.replace("{color}", color));
            }
        }
        if (highest){
            lore.add(Language.getMsg(player, Messages.UPGRADES_LORE_REPLACEMENT_UNLOCKED).replace("{color}", color));
        } else if (afford){
            lore.add(Language.getMsg(player, Messages.UPGRADES_LORE_REPLACEMENT_CLICK_TO_BUY).replace("{color}", color));
        } else {
            lore.add(Language.getMsg(player, Messages.UPGRADES_LORE_REPLACEMENT_INSUFFICIENT_MONEY).replace("{currency}", currencyMsg).replace("{color}", color));
        }
        im.setLore(lore);
        im.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);

        i.setItemMeta(im);
        return i;
    }

    @Override
    public void onClick(Player player, ClickType clickType, ITeam team) {
        purchase(player, team, true, true);
    }

    public UpgradeTier getNextTier(ITeam team) {
        int currentTier = team.getTeamUpgradeTiers().getOrDefault(getName(), -1);
        int nextTier = currentTier + 1;
        return nextTier < tiers.size() ? tiers.get(nextTier) : null;
    }

    public boolean purchaseFromDialog(Player player, ITeam team) {
        return purchase(player, team, false, false);
    }

    private boolean purchase(Player player, ITeam team, boolean updateInventory, boolean closeOnFailure) {
        UpgradeTier ut = getNextTier(team);
        if (ut == null) return false;

        int money = UpgradesManager.getMoney(player, ut.getCurrency());
        if (money < ut.getCost()) {
            Sounds.playSound(ConfigPath.SOUNDS_INSUFF_MONEY, player);
            player.sendMessage(Language.getMsg(player, Messages.SHOP_INSUFFICIENT_MONEY)
                    .replace("{currency}", UpgradesManager.getCurrencyMsg(player, ut))
                    .replace("{amount}", String.valueOf(ut.getCost() - money)));
            if (closeOnFailure) player.closeInventory();
            return false;
        }

        UpgradeBuyEvent event = new UpgradeBuyEvent(this, player, team);
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled()) return false;

        if (ut.getCurrency() == Material.AIR) {
            BedWars.getEconomy().buyAction(player, ut.getCost());
        } else {
            BedWars.getAPI().getShopUtil().takeMoney(player, ut.getCurrency(), ut.getCost());
        }

        team.getTeamUpgradeTiers().put(getName(), team.getTeamUpgradeTiers().getOrDefault(getName(), -1) + 1);
        Sounds.playSound(ConfigPath.SOUNDS_BOUGHT, player);
        for (UpgradeAction action : ut.getUpgradeActions()) {
            action.onBuy(player, team);
        }

        for (Player member : team.getMembers()) {
            member.sendMessage(Language.getMsg(member, Messages.UPGRADES_UPGRADE_BOUGHT_CHAT)
                    .replace("{playername}", player.getName())
                    .replace("{player}", player.getDisplayName())
                    .replace("{upgradeName}", ChatColor.stripColor(Language.getMsg(member,
                            Messages.UPGRADES_UPGRADE_TIER_ITEM_NAME.replace("{name}", getName()
                                    .replace("upgrade-", "")).replace("{tier}", ut.getName()))))
                    .replace("{color}", ""));
        }

        if (updateInventory && UpgradesManager.isWatchingUpgrades(player.getUniqueId())) {
            IArena arena = Arena.getArenaByPlayer(player);
            if (arena != null) {
                ImmutableMap<Integer, MenuContent> contents =
                        UpgradesManager.getMenuForArena(arena).getMenuContentBySlot();
                Inventory inventory = player.getOpenInventory().getTopInventory();
                for (Map.Entry<Integer, MenuContent> entry : contents.entrySet()) {
                    inventory.setItem(entry.getKey(), entry.getValue().getDisplayItem(player, team));
                }
            }
        }
        return true;
    }

    /**
     * Load a upgrade element tiers.
     *
     * @param upgradeTier tier.
     * @return false if something went wrong.
     */
    public boolean addTier(UpgradeTier upgradeTier) {
        for (UpgradeTier ut : tiers) {
            if (ut.getName().equalsIgnoreCase(upgradeTier.getName())) return false;
        }
        tiers.add(upgradeTier);
        return true;
    }

    @Override
    public String getName() {
        return name;
    }

    @Override
    public int getTierCount() {
        return tiers.size();
    }

    /**
     * @return tiers list.
     */
    public List<UpgradeTier> getTiers() {
        return Collections.unmodifiableList(tiers);
    }
}
