package rocha.minigames;

import org.bukkit.configuration.file.YamlConfiguration;
import rocha.aura.api.extension.ExtensionContext;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Old profile defaults, seeded verbatim from the master jar
 * (defaults/bedwars1058/* + defaults/aura/npcs.yml) into
 * {@code extensions/data/rocha-minigames/defaults/} on first boot
 * and never overwritten afterwards: an owner edit in the seeded
 * copy (shop prices, upgrades, sounds, arena files) is read back
 * on the next boot, and a legacy owner file in the old plugin
 * folders wins over the seeded default. Unlike the old bootstrap,
 * nothing here overwrites an existing file every boot.
 */
final class LegacyDefaults {
    static final List<String> RESOURCES = List.of(
            "defaults/bedwars1058/config.yml",
            "defaults/bedwars1058/generators.yml",
            "defaults/bedwars1058/levels.yml",
            "defaults/bedwars1058/rewards.yml",
            "defaults/bedwars1058/shop.yml",
            "defaults/bedwars1058/signs.yml",
            "defaults/bedwars1058/sounds.yml",
            "defaults/bedwars1058/upgrades2.yml",
            "defaults/bedwars1058/Arenas/snow_islands.yml",
            "defaults/bedwars1058/Arenas/snow_islands_solo.yml",
            "defaults/bedwars1058/Arenas/snow_islands_trios.yml",
            "defaults/bedwars1058/Arenas/speedway.yml",
            "defaults/bedwars1058/RochaMinigames/config.yml",
            "defaults/bedwars1058/RochaMinigames/kits.yml",
            "defaults/aura/npcs.yml");

    private LegacyDefaults() {}

    /** Seeds missing default files; returns what was created. */
    static List<String> seed(ExtensionContext context) {
        List<String> created = new ArrayList<>();
        for (String resource : RESOURCES) {
            File target = new File(context.dataFolder(), resource);
            if (target.isFile()) continue; // owner copy wins
            try (InputStream input = LegacyDefaults.class
                    .getClassLoader().getResourceAsStream(resource)) {
                if (input == null) continue;
                Files.createDirectories(target.getParentFile().toPath());
                Files.copy(input, target.toPath());
                created.add(resource);
            } catch (Exception ex) {
                context.logger().warning("Default antigo nao semeado "
                        + resource + ": " + ex.getMessage());
            }
        }
        if (!created.isEmpty())
            context.logger().info("Defaults do perfil antigo "
                    + "semeados (sem sobrescrever edicao): "
                    + created.size() + " arquivo(s) em defaults/.");
        return created;
    }

    static File seeded(ExtensionContext context, String relative) {
        return new File(context.dataFolder(),
                "defaults/bedwars1058/" + relative);
    }

    /** Legacy owner file first, seeded default second, else null. */
    static File preferLegacy(MinigamesConfig config,
                             ExtensionContext context,
                             String legacyName, String seededRelative) {
        for (File folder : config.legacyBedWarsFolders()) {
            File file = new File(folder, legacyName);
            if (file.isFile()) return file;
        }
        File seeded = seeded(context, seededRelative);
        return seeded.isFile() ? seeded : null;
    }

    // ---- shop prices / upgrade costs from the old files ----

    /** Catalog kind -> old shop.yml path (tier1 settings). */
    private static final Map<String, String> SHOP_PATHS = Map.ofEntries(
            Map.entry("WOOL", "blocks-category.category-content.wool"),
            Map.entry("CLAY", "blocks-category.category-content.clay"),
            Map.entry("GLASS", "blocks-category.category-content.glass"),
            Map.entry("WOOD", "blocks-category.category-content.wood"),
            Map.entry("END_STONE",
                    "blocks-category.category-content.stone"),
            Map.entry("OBSIDIAN",
                    "blocks-category.category-content.obsidian"),
            Map.entry("LADDER",
                    "blocks-category.category-content.ladder"),
            Map.entry("STONE_SWORD",
                    "melee-category.category-content.stone-sword"),
            Map.entry("IRON_SWORD",
                    "melee-category.category-content.iron-sword"),
            Map.entry("DIAMOND_SWORD",
                    "melee-category.category-content.diamond-sword"),
            Map.entry("KNOCKBACK_STICK",
                    "melee-category.category-content.stick"),
            Map.entry("CHAINMAIL_ARMOR",
                    "armor-category.category-content.chainmail"),
            Map.entry("IRON_ARMOR",
                    "armor-category.category-content.iron-armor"),
            Map.entry("DIAMOND_ARMOR",
                    "armor-category.category-content.diamond-armor"),
            Map.entry("SHEARS",
                    "tools-category.category-content.shears"),
            Map.entry("PICKAXE",
                    "tools-category.category-content.pickaxe"),
            Map.entry("AXE", "tools-category.category-content.axe"),
            Map.entry("BOW",
                    "ranged-category.category-content.bow1"),
            Map.entry("BOW2",
                    "ranged-category.category-content.bow2"),
            Map.entry("BOW3",
                    "ranged-category.category-content.bow3"),
            Map.entry("ARROWS",
                    "ranged-category.category-content.arrow"),
            Map.entry("SPEED_POTION",
                    "potions-category.category-content.speed-potion"),
            Map.entry("JUMP_POTION",
                    "potions-category.category-content.jump-potion"),
            Map.entry("INVISIBILITY_POTION",
                    "potions-category.category-content.invisibility"),
            Map.entry("GOLDEN_APPLE",
                    "utility-category.category-content.golden-apple"),
            Map.entry("ENDER_PEARL",
                    "utility-category.category-content.ender-pearl"),
            Map.entry("TNT", "utility-category.category-content.tnt"),
            Map.entry("FIREBALL",
                    "utility-category.category-content.fireball"),
            Map.entry("WATER_BUCKET",
                    "utility-category.category-content.water-bucket"),
            Map.entry("MAGIC_MILK",
                    "utility-category.category-content.magic-milk"),
            Map.entry("SPONGE",
                    "utility-category.category-content.sponge"),
            Map.entry("BEDBUG",
                    "utility-category.category-content.bedbug"),
            Map.entry("DREAM_DEFENDER",
                    "utility-category.category-content.dream-defender"),
            Map.entry("BRIDGE_EGG",
                    "utility-category.category-content.bridge-egg"),
            Map.entry("TOWER",
                    "utility-category.category-content.tower"),
            Map.entry("TRACKER",
                    "utility-category.category-content.tracker"));

    record Price(int cost, MatchRules.Currency currency) {}

    /** Prices read from an old shop.yml (custom owner prices win). */
    static Map<String, Price> shopPrices(File shopFile) {
        Map<String, Price> out = new LinkedHashMap<>();
        if (shopFile == null || !shopFile.isFile()) return out;
        YamlConfiguration yaml = YamlConfiguration
                .loadConfiguration(shopFile);
        for (var entry : SHOP_PATHS.entrySet()) {
            String base = entry.getValue()
                    + ".content-tiers.tier1.tier-settings";
            if (!yaml.contains(base + ".cost")) continue;
            int cost = yaml.getInt(base + ".cost", -1);
            MatchRules.Currency currency = currency(
                    yaml.getString(base + ".currency", ""));
            if (cost >= 0 && currency != null)
                out.put(entry.getKey(), new Price(cost, currency));
        }
        // Tool content tiers 2-4 (owner prices per tier).
        for (String tool : List.of("PICKAXE", "AXE")) {
            String base = SHOP_PATHS.get(tool)
                    + ".content-tiers.tier";
            for (int tier = 2; tier <= 4; tier++) {
                String path = base + tier + ".tier-settings";
                if (!yaml.contains(path + ".cost")) continue;
                int cost = yaml.getInt(path + ".cost", -1);
                MatchRules.Currency currency = currency(
                        yaml.getString(path + ".currency", ""));
                if (cost >= 0 && currency != null)
                    out.put(tool + "_" + tier,
                            new Price(cost, currency));
            }
        }
        return out;
    }

    private static MatchRules.Currency currency(String raw) {
        return switch (raw == null ? "" : raw.trim()
                .toLowerCase(Locale.ROOT)) {
            case "iron" -> MatchRules.Currency.IRON;
            case "gold" -> MatchRules.Currency.GOLD;
            case "diamond" -> MatchRules.Currency.DIAMOND;
            case "emerald" -> MatchRules.Currency.EMERALD;
            default -> null;
        };
    }

    /** Upgrade diamond costs per tier from upgrades2.yml. */
    static Map<String, int[]> upgradeCosts(File upgradesFile) {
        Map<String, int[]> out = new LinkedHashMap<>();
        if (upgradesFile == null || !upgradesFile.isFile()) return out;
        YamlConfiguration yaml = YamlConfiguration
                .loadConfiguration(upgradesFile);
        Map<String, String> paths = Map.of(
                "SHARPNESS", "upgrade-swords",
                "PROTECTION", "upgrade-armor",
                "HASTE", "upgrade-miner",
                "FORGE", "upgrade-forge",
                "HEAL_POOL", "upgrade-heal-pool",
                "DRAGON", "upgrade-dragon");
        for (var entry : paths.entrySet()) {
            List<Integer> costs = new ArrayList<>();
            for (int tier = 1; tier <= 8; tier++) {
                String path = entry.getValue() + ".tier-" + tier;
                if (!yaml.contains(path)) break;
                // Cost lives in the tier's receive/settings leaves;
                // accept the shapes the master file uses.
                int cost = yaml.getInt(path + ".cost", -1);
                if (cost < 0) cost = findCost(yaml, path);
                if (cost < 0) break;
                costs.add(cost);
            }
            if (!costs.isEmpty())
                out.put(entry.getKey(), costs.stream()
                        .mapToInt(Integer::intValue).toArray());
        }
        return out;
    }

    record TrapSettings(int startPrice, int increment, int limit) {}

    /** Trap queue pricing from upgrades2.yml default settings. */
    static TrapSettings trapSettings(File upgradesFile) {
        TrapSettings fallback = new TrapSettings(1, 1, 3);
        if (upgradesFile == null || !upgradesFile.isFile())
            return fallback;
        YamlConfiguration yaml = YamlConfiguration
                .loadConfiguration(upgradesFile);
        String base = "default-upgrades-settings.";
        return new TrapSettings(
                Math.max(0, yaml.getInt(base + "trap-start-price",
                        fallback.startPrice())),
                Math.max(0, yaml.getInt(
                        base + "trap-increment-price",
                        fallback.increment())),
                Math.max(1, yaml.getInt(base + "trap-queue-limit",
                        fallback.limit())));
    }

    private static int findCost(YamlConfiguration yaml, String base) {
        var section = yaml.getConfigurationSection(base);
        if (section == null) return -1;
        for (String key : section.getKeys(true))
            if (key.endsWith("cost") || key.endsWith("price"))
                return yaml.getInt(base + "." + key, -1);
        return -1;
    }
}
