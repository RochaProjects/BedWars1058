package com.andrei1058.bedwars.support.version.v26_3;

import com.andrei1058.bedwars.api.arena.IArena;
import com.andrei1058.bedwars.api.arena.shop.ShopHolo;
import com.andrei1058.bedwars.api.arena.team.ITeam;
import com.andrei1058.bedwars.api.arena.team.TeamColor;
import com.andrei1058.bedwars.api.entity.Despawnable;
import com.andrei1058.bedwars.api.server.VersionSupport;
import com.andrei1058.bedwars.support.version.common.VersionCommon;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.type.Bed;
import org.bukkit.block.data.type.Ladder;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.command.Command;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.inventory.InventoryEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** Paper 26.3 implementation of BedWars' server bridge, using public Paper/Bukkit APIs. */
public final class Paper263VersionSupport extends VersionSupport {
    private final NamespacedKey itemKey;
    private final NamespacedKey upgradeKey;

    public Paper263VersionSupport(Plugin plugin, String versionName) {
        super(plugin, versionName);
        this.itemKey = new NamespacedKey(plugin, "bedwars_item");
        this.upgradeKey = new NamespacedKey(plugin, "shop_upgrade");
        loadDefaultEffects();
    }

    @Override public void registerCommand(String name, Command command) { getPlugin().getServer().getCommandMap().register(name, command); }
    @Override public boolean isBukkitCommandRegistered(String command) { return getPlugin().getServer().getCommandMap().getCommand(command) != null; }
    @Override public void sendTitle(Player p, String title, String subtitle, int fadeIn, int stay, int fadeOut) { p.sendTitle(title == null ? " " : title, subtitle == null ? " " : subtitle, fadeIn, stay, fadeOut); }
    @Override public void playAction(Player p, String text) { p.sendActionBar(ChatColor.translateAlternateColorCodes('&', text)); }
    @Override public ItemStack getItemInHand(Player p) { return p.getInventory().getItemInMainHand(); }
    @Override public void hideEntity(Entity e, Player p) { p.hideEntity(getPlugin(), e); }

    @Override public boolean isArmor(ItemStack item) { return item != null && (item.getType().name().endsWith("_HELMET") || item.getType().name().endsWith("_CHESTPLATE") || item.getType().name().endsWith("_LEGGINGS") || item.getType().name().endsWith("_BOOTS") || item.getType() == Material.ELYTRA); }
    @Override public boolean isTool(ItemStack item) { return item != null && (isSword(item) || isAxe(item) || item.getType().name().endsWith("_PICKAXE") || item.getType().name().endsWith("_SHOVEL") || item.getType().name().endsWith("_HOE")); }
    @Override public boolean isSword(ItemStack item) { return item != null && item.getType().name().endsWith("_SWORD"); }
    @Override public boolean isAxe(ItemStack item) { return item != null && item.getType().name().endsWith("_AXE"); }
    @Override public boolean isBow(ItemStack item) { return item != null && (item.getType() == Material.BOW || item.getType() == Material.CROSSBOW); }
    @Override public boolean isProjectile(ItemStack item) { return item != null && switch (item.getType()) { case EGG, SNOWBALL, ENDER_PEARL, FIRE_CHARGE, FIREWORK_ROCKET, ARROW, SPECTRAL_ARROW, TRIDENT, EXPERIENCE_BOTTLE, SPLASH_POTION, LINGERING_POTION, WIND_CHARGE -> true; default -> false; }; }
    @Override public boolean isInvisibilityPotion(ItemStack item) {
        if (item == null || item.getType() != Material.POTION || !(item.getItemMeta() instanceof PotionMeta meta)) return false;
        return (meta.hasBasePotionType() && meta.getBasePotionType().name().contains("INVISIBILITY"))
                || meta.hasCustomEffect(PotionEffectType.INVISIBILITY);
    }
    @Override public void registerEntities() {
        Bukkit.getPluginManager().registerEvents(new Listener() {
            @EventHandler(ignoreCancelled = true)
            public void onUtilityTarget(EntityTargetLivingEntityEvent event) {
                Despawnable despawnable = getDespawnablesList().get(event.getEntity().getUniqueId());
                if (event.getTarget() != null && despawnable != null && despawnable.getTeam() != null
                        && !isValidUtilityTarget(despawnable.getTeam(), event.getTarget())) {
                    event.setCancelled(true);
                }
            }
        }, getPlugin());
    }

    @Override public void spawnShop(Location loc, String nameKey, List<Player> players, IArena arena) {
        if (loc.getWorld() == null) return;
        Villager villager = loc.getWorld().spawn(loc, Villager.class);
        villager.setAI(false); villager.setRemoveWhenFarAway(false); villager.setCollidable(false); villager.setInvulnerable(true); villager.setSilent(true);
        for (Player player : players) {
            String[] lines = com.andrei1058.bedwars.api.language.Language.getMsg(player, nameKey).split(",");
            ArmorStand first = holo(lines[0], loc.clone().add(0, lines.length == 1 ? 1.85 : 2.1, 0));
            ArmorStand second = lines.length == 1 ? null : holo(lines[1], loc.clone().add(0, 1.85, 0));
            new ShopHolo(com.andrei1058.bedwars.api.language.Language.getPlayerLanguage(player).getIso(), first, second, loc, arena);
        }
        ShopHolo.getShopHolo().stream().filter(h -> h.getA() == arena).forEach(ShopHolo::update);
    }
    private ArmorStand holo(String text, Location loc) { ArmorStand stand = loc.getWorld().spawn(loc, ArmorStand.class); stand.setGravity(false); stand.setVisible(false); stand.setCustomNameVisible(true); stand.setCustomName(text); return stand; }

    @Override public double getDamage(ItemStack item) {
        if (item == null) return 0;
        double base = switch (item.getType()) {
            case WOODEN_SWORD, GOLDEN_SWORD -> 4; case STONE_SWORD -> 5; case IRON_SWORD -> 6; case DIAMOND_SWORD, NETHERITE_SWORD -> 7;
            case WOODEN_AXE, GOLDEN_AXE -> 7; case STONE_AXE -> 9; case IRON_AXE -> 9; case DIAMOND_AXE, NETHERITE_AXE -> 9;
            default -> 1;
        };
        ItemMeta meta = item.getItemMeta();
        if (meta != null && meta.hasAttributeModifiers()) for (var modifier : meta.getAttributeModifiers(Attribute.ATTACK_DAMAGE)) base += modifier.getAmount();
        return base;
    }
    @Override public void spawnSilverfish(Location loc, ITeam team, double speed, double health, int despawn, double damage) { spawnUtility(loc, team, EntityType.SILVERFISH, speed, health, despawn, damage); }
    @Override public void spawnIronGolem(Location loc, ITeam team, double speed, double health, int despawn) { spawnUtility(loc, team, EntityType.IRON_GOLEM, speed, health, despawn, 4); }
    private void spawnUtility(Location loc, ITeam team, EntityType type, double speed, double health, int despawn, double damage) {
        if (loc.getWorld() == null) return;
        LivingEntity entity = (LivingEntity) loc.getWorld().spawnEntity(loc, type);
        entity.setRemoveWhenFarAway(false); entity.setPersistent(true); entity.setCustomNameVisible(true);
        if (entity instanceof Mob mob) mob.setAggressive(true);
        if (entity.getAttribute(Attribute.MOVEMENT_SPEED) != null) entity.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(speed);
        if (entity.getAttribute(Attribute.MAX_HEALTH) != null) { entity.getAttribute(Attribute.MAX_HEALTH).setBaseValue(health); entity.setHealth(Math.min(health, entity.getAttribute(Attribute.MAX_HEALTH).getValue())); }
        if (entity.getAttribute(Attribute.ATTACK_DAMAGE) != null) entity.getAttribute(Attribute.ATTACK_DAMAGE).setBaseValue(damage);
        // The API's despawn tracker supplies BedWars kill attribution and lifetime handling.
        String name = type == EntityType.SILVERFISH ? com.andrei1058.bedwars.api.language.Messages.SHOP_UTILITY_NPC_SILVERFISH_NAME : com.andrei1058.bedwars.api.language.Messages.SHOP_UTILITY_NPC_IRON_GOLEM_NAME;
        new com.andrei1058.bedwars.api.entity.Despawnable(entity, team, despawn, name,
                type == EntityType.SILVERFISH ? com.andrei1058.bedwars.api.events.player.PlayerKillEvent.PlayerKillCause.SILVERFISH_FINAL_KILL : com.andrei1058.bedwars.api.events.player.PlayerKillEvent.PlayerKillCause.IRON_GOLEM_FINAL_KILL,
                type == EntityType.SILVERFISH ? com.andrei1058.bedwars.api.events.player.PlayerKillEvent.PlayerKillCause.SILVERFISH : com.andrei1058.bedwars.api.events.player.PlayerKillEvent.PlayerKillCause.IRON_GOLEM);
        trackUtilityTargets((Mob) entity, team);
    }
    private void trackUtilityTargets(Mob mob, ITeam team) {
        new BukkitRunnable() {
            @Override
            public void run() {
                Despawnable despawnable = getDespawnablesList().get(mob.getUniqueId());
                if (mob.isDead() || despawnable == null || despawnable.getTeam() != team || team.getArena() == null) {
                    cancel();
                    return;
                }
                if (!mob.isValid()) return;
                var followRange = mob.getAttribute(Attribute.FOLLOW_RANGE);
                double range = followRange == null ? 16.0 : followRange.getValue();
                double closestDistanceSquared = range * range;
                Location mobLocation = mob.getLocation();
                LivingEntity closestTarget = null;
                for (Entity nearby : mob.getNearbyEntities(range, range, range)) {
                    if (!(nearby instanceof LivingEntity living) || living == mob || !isValidUtilityTarget(team, living)) continue;
                    double distanceSquared = mobLocation.distanceSquared(living.getLocation());
                    if (distanceSquared <= closestDistanceSquared) {
                        closestDistanceSquared = distanceSquared;
                        closestTarget = living;
                    }
                }
                if (mob.getTarget() != closestTarget) mob.setTarget(closestTarget);
            }
        }.runTaskTimer(getPlugin(), 1L, 10L);
    }
    private boolean isValidUtilityTarget(ITeam team, LivingEntity target) {
        if (target == null || target.isDead() || !target.isValid()) return false;
        if (target instanceof Player player) {
            IArena arena = team.getArena();
            if (arena == null) return false;
            var playerId = player.getUniqueId();
            return player.isOnline() && !team.wasMember(playerId)
                    && !arena.isReSpawning(playerId) && !arena.isSpectator(playerId);
        }
        Despawnable targetDespawnable = getDespawnablesList().get(target.getUniqueId());
        return targetDespawnable == null || targetDespawnable.getTeam() != team;
    }
    @Override public void minusAmount(Player p, ItemStack item, int amount) { int left = item.getAmount() - amount; if (left <= 0) { if (p.getInventory().getItemInOffHand().equals(item)) p.getInventory().setItemInOffHand(null); else p.getInventory().removeItem(item); } else item.setAmount(left); p.updateInventory(); }
    @Override public void setSource(TNTPrimed tnt, Player owner) { tnt.setSource(owner); }
    @Override public void voidKill(Player p) { p.setHealth(0); }
    @Override public void hideArmor(Player victim, Player receiver) { receiver.sendEquipmentChange(victim, Map.of(EquipmentSlot.HEAD, new ItemStack(Material.AIR), EquipmentSlot.CHEST, new ItemStack(Material.AIR), EquipmentSlot.LEGS, new ItemStack(Material.AIR), EquipmentSlot.FEET, new ItemStack(Material.AIR))); }
    @Override public void showArmor(Player victim, Player receiver) { receiver.sendEquipmentChange(victim, Map.of(EquipmentSlot.HEAD, item(victim.getInventory().getHelmet()), EquipmentSlot.CHEST, item(victim.getInventory().getChestplate()), EquipmentSlot.LEGS, item(victim.getInventory().getLeggings()), EquipmentSlot.FEET, item(victim.getInventory().getBoots()))); }
    private ItemStack item(ItemStack item) { return item == null ? new ItemStack(Material.AIR) : item; }
    @Override public void spawnDragon(Location loc, ITeam team) { if (loc.getWorld() != null) { EnderDragon dragon = (EnderDragon) loc.getWorld().spawnEntity(loc, EntityType.ENDER_DRAGON); dragon.setPhase(EnderDragon.Phase.CIRCLING); } }
    @Override public void colorBed(ITeam team) { for (int x=-1;x<=1;x++) for (int z=-1;z<=1;z++) { BlockState state=team.getBed().clone().add(x,0,z).getBlock().getState(); if(state instanceof Bed){state.setType(team.getColor().bedMaterial());state.update();} } }
    @Override public void registerTntWhitelist(float endStoneBlast, float glassBlast) {
        try {
            java.lang.reflect.Field resistance=BlockBehaviour.class.getDeclaredField("explosionResistance");
            resistance.setAccessible(true);
            resistance.setFloat(Blocks.END_STONE,endStoneBlast);
            resistance.setFloat(Blocks.GLASS,glassBlast);
            resistance.setFloat(Blocks.GLASS_PANE,glassBlast);
            resistance.setFloat(Blocks.TINTED_GLASS,glassBlast);
            for(net.minecraft.world.level.block.Block block:Blocks.STAINED_GLASS.asList())resistance.setFloat(block,glassBlast);
            for(net.minecraft.world.level.block.Block block:Blocks.STAINED_GLASS_PANE.asList())resistance.setFloat(block,glassBlast);
        } catch (ReflectiveOperationException | IllegalArgumentException e) {
            getPlugin().getLogger().severe("Could not configure Paper 26.3 TNT blast resistance: "+e.getMessage());
        }
    }
    @Override public void setBlockTeamColor(Block block, TeamColor color) { String type=block.getType().name(); if(type.contains("STAINED_GLASS")||type.equals("GLASS")) block.setType(color.glassMaterial()); else if(type.endsWith("_TERRACOTTA")) block.setType(color.glazedTerracottaMaterial()); else if(type.endsWith("_WOOL")) block.setType(color.woolMaterial()); }
    @Override public void setCollide(Player p, IArena arena, boolean value) { p.setCollidable(value); if(arena!=null) arena.updateSpectatorCollideRule(p,value); }

    @Override public ItemStack addCustomData(ItemStack item, String data) {
        if (item.isEmpty()) return item;
        if (!item.editPersistentDataContainer(container -> container.set(itemKey, PersistentDataType.STRING, data))) {
            throw new IllegalStateException("Could not add custom data to " + item.getType());
        }
        return item;
    }
    @Override public ItemStack setTag(ItemStack item, String key, String value) {
        ItemMeta meta=item.getItemMeta();
        if(meta instanceof PotionMeta potionMeta) {
            if(key.equalsIgnoreCase("Potion")) {
                String type=value.substring(value.indexOf(':')+1).toUpperCase(Locale.ROOT);
                try { potionMeta.setBasePotionType(org.bukkit.potion.PotionType.valueOf(type)); } catch (IllegalArgumentException ignored) { }
            } else if(key.equalsIgnoreCase("CustomPotionColor")) {
                try { potionMeta.setColor(Color.fromRGB(Integer.decode(value))); } catch (RuntimeException ignored) { }
            }
        }
        meta.getPersistentDataContainer().set(new NamespacedKey(getPlugin(), key.toLowerCase(Locale.ROOT)),PersistentDataType.STRING,value);
        item.setItemMeta(meta); return item;
    }
    @Override public String getTag(ItemStack item, String key) {
        if(item==null||!item.hasItemMeta()) return null;
        ItemMeta meta=item.getItemMeta();
        if(meta instanceof PotionMeta potionMeta) {
            if(key.equalsIgnoreCase("Potion")&&potionMeta.hasBasePotionType())return "minecraft:"+potionMeta.getBasePotionType().getKey().getKey();
            if(key.equalsIgnoreCase("CustomPotionColor")&&potionMeta.hasColor())return String.valueOf(potionMeta.getColor().asRGB());
        }
        return meta.getPersistentDataContainer().get(new NamespacedKey(getPlugin(),key.toLowerCase(Locale.ROOT)),PersistentDataType.STRING);
    }
    @Override public boolean isCustomBedWarsItem(ItemStack item) { return item!=null&&item.hasItemMeta()&&item.getItemMeta().getPersistentDataContainer().has(itemKey,PersistentDataType.STRING); }
    @Override public String getCustomData(ItemStack item) { return item==null||!item.hasItemMeta()?null:item.getItemMeta().getPersistentDataContainer().get(itemKey,PersistentDataType.STRING); }
    @Override public ItemStack colourItem(ItemStack item, ITeam team) { if(item==null)return null; String t=item.getType().name(); if(isBed(item.getType()))return new ItemStack(team.getColor().bedMaterial(),item.getAmount()); if(t.endsWith("_STAINED_GLASS_PANE"))return new ItemStack(team.getColor().glassPaneMaterial(),item.getAmount()); if(t.contains("STAINED_GLASS")||t.equals("GLASS"))return new ItemStack(team.getColor().glassMaterial(),item.getAmount()); if(t.endsWith("_TERRACOTTA"))return new ItemStack(team.getColor().glazedTerracottaMaterial(),item.getAmount()); if(t.endsWith("_WOOL"))return new ItemStack(team.getColor().woolMaterial(),item.getAmount()); return item; }
    @Override public ItemStack createItemStack(String material, int amount, short data) { try{return new ItemStack(Material.valueOf(material.toUpperCase(Locale.ROOT)),amount);}catch(Exception e){getPlugin().getLogger().warning(material+" is not a valid material");return new ItemStack(Material.BEDROCK,amount);} }
    @Override public Material materialFireball(){return Material.FIRE_CHARGE;} @Override public Material materialPlayerHead(){return Material.PLAYER_HEAD;} @Override public Material materialSnowball(){return Material.SNOWBALL;}
    @Override public Material materialGoldenHelmet(){return Material.GOLDEN_HELMET;} @Override public Material materialGoldenChestPlate(){return Material.GOLDEN_CHESTPLATE;} @Override public Material materialGoldenLeggings(){return Material.GOLDEN_LEGGINGS;}
    @Override public Material materialNetheriteHelmet(){return Material.NETHERITE_HELMET;} @Override public Material materialNetheriteChestPlate(){return Material.NETHERITE_CHESTPLATE;} @Override public Material materialNetheriteLeggings(){return Material.NETHERITE_LEGGINGS;}
    @Override public Material materialElytra(){return Material.ELYTRA;} @Override public Material materialCake(){return Material.CAKE;} @Override public Material materialCraftingTable(){return Material.CRAFTING_TABLE;} @Override public Material materialEnchantingTable(){return Material.ENCHANTING_TABLE;} @Override public Material woolMaterial(){return Material.WHITE_WOOL;}
    @Override public void setJoinSignBackground(BlockState state, Material material){if(state.getBlockData() instanceof WallSign sign)state.getBlock().getRelative(sign.getFacing().getOppositeFace()).setType(material);}
    @Override public String getShopUpgradeIdentifier(ItemStack item){return Objects.toString(item==null||!item.hasItemMeta()?null:item.getItemMeta().getPersistentDataContainer().get(upgradeKey,PersistentDataType.STRING), "null");}
    @Override public ItemStack setShopUpgradeIdentifier(ItemStack item,String identifier){ItemMeta meta=item.getItemMeta();meta.getPersistentDataContainer().set(upgradeKey,PersistentDataType.STRING,identifier);item.setItemMeta(meta);return item;}
    @Override public ItemStack getPlayerHead(Player player, ItemStack copyTagFrom) {
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        ItemMeta sourceMeta = copyTagFrom == null ? null : copyTagFrom.getItemMeta();
        ItemMeta headMeta = sourceMeta == null
                ? head.getItemMeta()
                : Bukkit.getItemFactory().asMetaFor(sourceMeta, Material.PLAYER_HEAD);
        if (!(headMeta instanceof SkullMeta skullMeta)) {
            throw new IllegalStateException("Paper did not provide SkullMeta for PLAYER_HEAD");
        }
        skullMeta.setOwningPlayer(player);
        head.setItemMeta(skullMeta);
        return head;
    }
    @Override public void sendPlayerSpawnPackets(Player player, IArena arena) {
        if (player == null || arena == null || !arena.isPlayer(player)
                || arena.getRespawnSessions().containsKey(player)) return;
        for (Player receiver : arena.getPlayers()) {
            if (receiver == null || receiver.equals(player) || arena.getRespawnSessions().containsKey(receiver)
                    || !receiver.getWorld().equals(player.getWorld())
                    || receiver.getLocation().distanceSquared(player.getLocation())
                    > (double) arena.getRenderDistance() * arena.getRenderDistance()) continue;
            receiver.showPlayer(getPlugin(), player);
            if (receiver.hasPotionEffect(PotionEffectType.INVISIBILITY)) {
                hideArmor(receiver, player);
            } else {
                player.showPlayer(getPlugin(), receiver);
                showArmor(receiver, player);
            }
        }
        for (Player spectator : arena.getSpectators()) {
            if (spectator == null || spectator.equals(player)) continue;
            player.hidePlayer(getPlugin(), spectator);
            if (spectator.getWorld().equals(player.getWorld())
                    && spectator.getLocation().distanceSquared(player.getLocation())
                    <= (double) arena.getRenderDistance() * arena.getRenderDistance()) {
                spectator.showPlayer(getPlugin(), player);
            }
        }
    }
    @Override public String getInventoryName(InventoryEvent event) { return event.getView().getTitle(); }
    @Override public void setUnbreakable(ItemMeta meta) { meta.setUnbreakable(true); }
    @Override public int getVersion(){return 10;}
    @Override public void registerVersionListeners(){new VersionCommon(this);}
    @Override public String getMainLevel(){return Bukkit.getWorlds().isEmpty()?"world":Bukkit.getWorlds().get(0).getName();}
    @Override public Fireball setFireballDirection(Fireball fireball,Vector direction){fireball.setDirection(direction);return fireball;}
    @Override public void playRedStoneDot(Player player){for(Player other:player.getWorld().getPlayers())if(other!=player)other.spawnParticle(Particle.DUST,player.getLocation().add(0,2.6,0),1,0,0,0,0,new Particle.DustOptions(Color.RED,1));}
    @Override public void clearArrowsFromPlayerBody(Player player){}
    @Override public void placeTowerBlocks(Block block,IArena arena,TeamColor color,int x,int y,int z){Block placed=block.getRelative(x,y,z);placed.setType(color.woolMaterial());arena.addPlacedBlock(placed);}
    @Override public void placeLadder(Block block,int x,int y,int z,IArena arena,int data){Block placed=block.getRelative(x,y,z);placed.setType(Material.LADDER);Ladder ladder=(Ladder)placed.getBlockData();arena.addPlacedBlock(placed);switch(data){case 2->ladder.setFacing(BlockFace.NORTH);case 3->ladder.setFacing(BlockFace.SOUTH);case 4->ladder.setFacing(BlockFace.WEST);case 5->ladder.setFacing(BlockFace.EAST);default->{}}placed.setBlockData(ladder);}
    @Override public void playVillagerEffect(Player player,Location location){player.spawnParticle(Particle.HAPPY_VILLAGER,location,1);}
}
