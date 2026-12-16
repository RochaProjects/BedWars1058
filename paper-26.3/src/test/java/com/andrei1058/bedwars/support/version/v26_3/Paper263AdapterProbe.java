package com.andrei1058.bedwars.support.version.v26_3;

import com.andrei1058.bedwars.api.BedWars;
import com.andrei1058.bedwars.api.arena.IArena;
import com.andrei1058.bedwars.api.arena.team.ITeam;
import com.andrei1058.bedwars.api.entity.Despawnable;
import com.andrei1058.bedwars.api.server.VersionSupport;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Mob;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class Paper263AdapterProbe extends JavaPlugin implements Listener {
    private final List<Mob> probeMobs = new ArrayList<>();
    private VersionSupport versionSupport;
    private BedWars bedWars;
    private boolean awaitingArenaReload;
    private String resetWorldName;
    private int resetBlockX;
    private int resetBlockY;
    private int resetBlockZ;
    private BlockData originalResetBlockData;

    @Override
    public void onEnable() {
        var registration = Bukkit.getServicesManager().getRegistration(BedWars.class);
        require(registration != null, "BedWars API service is unavailable");
        bedWars = registration.getProvider();
        VersionSupport support = bedWars.getVersionSupport();
        versionSupport = support;
        Bukkit.getPluginManager().registerEvents(this, this);

        ItemStack customInvisibility = potion(PotionType.WATER);
        PotionMeta customMeta = (PotionMeta) customInvisibility.getItemMeta();
        customMeta.addCustomEffect(new PotionEffect(PotionEffectType.INVISIBILITY, 600, 0), true);
        customInvisibility.setItemMeta(customMeta);
        require(support.isInvisibilityPotion(customInvisibility), "custom invisibility potion was not detected");
        require(support.isInvisibilityPotion(potion(PotionType.INVISIBILITY)), "base invisibility potion was not detected");
        require(!support.isInvisibilityPotion(potion(PotionType.WATER)), "water potion was detected as invisibility");
        require(!support.isInvisibilityPotion(null), "null item was detected as invisibility");
        require(support.isProjectile(new ItemStack(Material.EXPERIENCE_BOTTLE)),
                "experience bottle was not recognized as a projectile");
        require(support.isProjectile(new ItemStack(Material.SPLASH_POTION)),
                "splash potion was not recognized as a projectile");
        require(support.isProjectile(new ItemStack(Material.LINGERING_POTION)),
                "lingering potion was not recognized as a projectile");
        require(support.isProjectile(new ItemStack(Material.WIND_CHARGE)),
                "wind charge was not recognized as a projectile");
        require(!support.isProjectile(new ItemStack(Material.POTION)), "drinkable potion was detected as a projectile");
        require(support.getDamage(new ItemStack(Material.WOODEN_SWORD)) == 4, "wooden sword damage is incorrect");
        require(support.getDamage(new ItemStack(Material.IRON_SWORD)) == 6, "iron sword damage is incorrect");
        require(support.getDamage(new ItemStack(Material.STONE_AXE)) == 9, "stone axe damage is incorrect");
        ItemStack potionTags = support.setTag(potion(PotionType.WATER), "Potion", "minecraft:invisibility");
        potionTags = support.setTag(potionTags, "CustomPotionColor", "12345");
        require("minecraft:invisibility".equals(support.getTag(potionTags, "Potion")),
                "potion base type was not preserved through the tag API");
        require("12345".equals(support.getTag(potionTags, "CustomPotionColor")),
                "custom potion color was not preserved through the tag API");

        ItemStack source = new ItemStack(Material.PAPER);
        ItemMeta sourceMeta = source.getItemMeta();
        sourceMeta.setDisplayName("Probe Head");
        sourceMeta.setLore(List.of("metadata survives conversion"));
        sourceMeta.addEnchant(Enchantment.UNBREAKING, 1, true);
        sourceMeta.getPersistentDataContainer().set(new NamespacedKey(this, "probe"), PersistentDataType.STRING, "preserved");
        source.setItemMeta(sourceMeta);
        source = support.addCustomData(source, "PROBE_CUSTOM_DATA");

        ItemStack head = support.getPlayerHead(null, source);
        require(head.getType() == Material.PLAYER_HEAD, "output is not a player head");
        ItemMeta headMeta = head.getItemMeta();
        require("Probe Head".equals(headMeta.getDisplayName()), "display name was not preserved");
        require(List.of("metadata survives conversion").equals(headMeta.getLore()), "lore was not preserved");
        require(headMeta.hasEnchant(Enchantment.UNBREAKING), "enchantment was not preserved");
        require("preserved".equals(headMeta.getPersistentDataContainer()
                .get(new NamespacedKey(this, "probe"), PersistentDataType.STRING)), "custom PDC was not preserved");
        require("PROBE_CUSTOM_DATA".equals(support.getCustomData(head)), "BedWars item data was not preserved");

        verifyGlassBlastResistance();
        getLogger().info("Paper 26.3 potion, item damage, head metadata, and blast resistance checks passed.");
        Bukkit.getScheduler().runTaskLater(this, () -> verifyUtilityMobTargeting(bedWars, support), 120L);
    }

    @Override
    public void onDisable() {
        removeProbeMobs();
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        if (!awaitingArenaReload || !event.getWorld().getName().equalsIgnoreCase(resetWorldName)) return;
        awaitingArenaReload = false;
        Bukkit.getScheduler().runTaskLater(this, () -> verifyArenaReset(event.getWorld()), 5L);
    }

    private void verifyGlassBlastResistance() {
        YamlConfiguration config = YamlConfiguration.loadConfiguration(new File(
                "plugins/AuraEssentials/Extencoes/data/BedWarsAndMinigames/BedWars1058/config.yml"));
        float configuredGlassResistance = (float) config.getDouble("blast-protection.glass");
        float configuredEndStoneResistance = (float) config.getDouble("blast-protection.end-stone");
        try {
            Field resistance = BlockBehaviour.class.getDeclaredField("explosionResistance");
            resistance.setAccessible(true);
            require(Float.compare(resistance.getFloat(Blocks.GLASS), configuredGlassResistance) == 0,
                    "standard glass resistance does not match configuration");
            require(Float.compare(resistance.getFloat(Blocks.STAINED_GLASS.asList().get(0)), configuredGlassResistance) == 0,
                    "stained glass resistance does not match configuration");
            require(Float.compare(resistance.getFloat(Blocks.TINTED_GLASS), configuredGlassResistance) == 0,
                    "tinted glass resistance does not match configuration");
            require(Float.compare(resistance.getFloat(Blocks.GLASS_PANE), configuredGlassResistance) == 0,
                    "glass pane resistance does not match configuration");
            require(Float.compare(resistance.getFloat(Blocks.STAINED_GLASS_PANE.asList().get(0)), configuredGlassResistance) == 0,
                    "stained glass pane resistance does not match configuration");
            require(Float.compare(resistance.getFloat(Blocks.END_STONE), configuredEndStoneResistance) == 0,
                    "end stone resistance does not match configuration");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Could not inspect Paper block blast resistance", e);
        }
    }

    private void verifyUtilityMobTargeting(BedWars bedWars, VersionSupport support) {
        IArena arena = bedWars.getArenaUtil().getArenaByName("snow_islands");
        require(arena != null, "test arena is not loaded");
        List<ITeam> teams = arena.getTeams();
        require(teams.size() >= 2, "test arena does not have two teams");
        ITeam ownerTeam = teams.get(0);
        ITeam enemyTeam = teams.get(1);
        World world = arena.getWorld();
        require(world != null, "test arena world is unavailable");
        Location center = ownerTeam.getSpawn().clone().add(0, 1, 0);
        center.getChunk().load();
        Set<UUID> existingDespawns = new HashSet<>(support.getDespawnablesList().keySet());

        support.spawnSilverfish(center, ownerTeam, 0.25, 12, 30, 2);
        Mob firstSilverfish = findSpawnedMob(support, existingDespawns, EntityType.SILVERFISH);
        probeMobs.add(firstSilverfish);
        support.spawnSilverfish(center.clone().add(1, 0, 0), ownerTeam, 0.25, 12, 30, 2);
        Mob secondSilverfish = findSpawnedMob(support, existingDespawns, EntityType.SILVERFISH, firstSilverfish.getUniqueId());
        probeMobs.add(secondSilverfish);
        support.spawnIronGolem(center.clone().add(2, 0, 0), enemyTeam, 0.3, 30, 30);
        Mob enemyGolem = findSpawnedMob(support, existingDespawns, EntityType.IRON_GOLEM,
                firstSilverfish.getUniqueId(), secondSilverfish.getUniqueId());
        probeMobs.add(enemyGolem);

        require(firstSilverfish.isCustomNameVisible(), "silverfish name is not visible");
        require(enemyGolem.isCustomNameVisible(), "golem name is not visible");
        require(firstSilverfish.getAttribute(Attribute.MAX_HEALTH).getBaseValue() == 12,
                "silverfish health attribute was not applied");
        require(enemyGolem.getAttribute(Attribute.MAX_HEALTH).getBaseValue() == 30,
                "golem health attribute was not applied");

        Bukkit.getScheduler().runTaskLater(this, () -> {
            try {
                require(firstSilverfish.getTarget() == enemyGolem,
                        "silverfish did not target the enemy-team utility mob");
                require(secondSilverfish.getTarget() == enemyGolem,
                        "same-team silverfish selection did not prefer the enemy utility mob");
                require(enemyGolem.getTarget() == firstSilverfish || enemyGolem.getTarget() == secondSilverfish,
                        "golem did not target the enemy-team utility mob");
                getLogger().info("Paper 26.3 utility mob targeting checks passed.");
                verifyArenaReset(arena, ownerTeam);
            } finally {
                removeProbeMobs();
            }
        }, 12L);
    }

    private void verifyArenaReset(IArena arena, ITeam team) {
        verifyBlockTeamColor(team);
        Location marker = team.getSpawn().clone().subtract(0, 1, 0);
        Block markerBlock = marker.getBlock();
        resetWorldName = arena.getWorldName();
        resetBlockX = markerBlock.getX();
        resetBlockY = markerBlock.getY();
        resetBlockZ = markerBlock.getZ();
        originalResetBlockData = markerBlock.getBlockData().clone();
        markerBlock.setType(Material.GOLD_BLOCK, false);
        require(markerBlock.getType() == Material.GOLD_BLOCK, "could not mark the test arena before reset");
        awaitingArenaReload = true;
        arena.restart();
    }

    private void verifyBlockTeamColor(ITeam team) {
        Block block = team.getSpawn().clone().add(0, 2, 0).getBlock();
        BlockData original = block.getBlockData().clone();
        try {
            block.setType(Material.TINTED_GLASS, false);
            versionSupport.setBlockTeamColor(block, team.getColor());
            require(block.getType() == Material.TINTED_GLASS, "tinted glass was unexpectedly recolored");
            block.setType(Material.RED_STAINED_GLASS, false);
            versionSupport.setBlockTeamColor(block, team.getColor());
            require(block.getType() == team.getColor().glassMaterial(), "stained glass was not recolored for its team");
        } finally {
            block.setBlockData(original, false);
        }
    }

    private void verifyArenaReset(World restoredWorld) {
        Block restoredBlock = restoredWorld.getBlockAt(resetBlockX, resetBlockY, resetBlockZ);
        require(originalResetBlockData.equals(restoredBlock.getBlockData()),
                "internal world restore did not restore the modified block");
        require(bedWars.getArenaUtil().getArenaByName(resetWorldName) != null,
                "arena was not re-enabled after internal world restore");
        getLogger().info("Paper 26.3 internal arena reset check passed.");
        Bukkit.getPluginManager().disablePlugin(this);
    }

    private Mob findSpawnedMob(VersionSupport support, Set<UUID> existingDespawns, EntityType type, UUID... excludedIds) {
        Set<UUID> excluded = Set.of(excludedIds);
        return support.getDespawnablesList().values().stream()
                .map(Despawnable::getEntity)
                .filter(Mob.class::isInstance)
                .map(Mob.class::cast)
                .filter(mob -> mob.getType() == type)
                .filter(mob -> !existingDespawns.contains(mob.getUniqueId()) && !excluded.contains(mob.getUniqueId()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("test " + type + " was not registered as despawnable"));
    }

    private void removeProbeMobs() {
        for (Mob mob : probeMobs) {
            if (versionSupport != null) versionSupport.getDespawnablesList().remove(mob.getUniqueId());
            mob.remove();
        }
        probeMobs.clear();
    }

    private ItemStack potion(PotionType type) {
        ItemStack potion = new ItemStack(Material.POTION);
        PotionMeta meta = (PotionMeta) potion.getItemMeta();
        meta.setBasePotionType(type);
        potion.setItemMeta(meta);
        return potion;
    }

    private void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
