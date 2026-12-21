package rocha.minigames;

import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regressions from the master-parity audit: generator holograms,
 * Java shop/upgrades chest blocked by the engine's own
 * InventoryOpen guard, and the tracker compass given free in the
 * starting kit instead of being bought.
 */
class BedwarsParityFixTest {

    @Test
    void shopAndUpgradesMenusPassTheInventoryGuard() {
        // The villager click opens these holders; the guard used to
        // cancel them for Java while Bedrock forms opened fine.
        assertTrue(BedwarsEngine.inventoryAllowed(
                new BedwarsShop.Holder(UUID.randomUUID(), false),
                "CHEST"));
        assertTrue(BedwarsEngine.inventoryAllowed(
                new BedwarsShop.Holder(UUID.randomUUID(), true),
                "CHEST"));
        assertTrue(BedwarsShop.isMenuHolder(
                new BedwarsShop.Holder(UUID.randomUUID(), false)));
        // Real containers / villager trade stay blocked in a match.
        assertFalse(BedwarsEngine.inventoryAllowed(null,
                "CHEST"));
        assertFalse(BedwarsEngine.inventoryAllowed(null,
                "MERCHANT"));
        assertFalse(BedwarsEngine.inventoryAllowed(
                new InventoryHolder() {
                    @Override public Inventory getInventory() {
                        return null;
                    }
                }, "CHEST"));
        // Own inventory always opens.
        assertTrue(BedwarsEngine.inventoryAllowed(null,
                "PLAYER"));
        assertTrue(BedwarsEngine.inventoryAllowed(null,
                "CRAFTING"));
    }

    @Test
    void trackerIsBoughtNotStartingKit() {
        var tracker = BedwarsShop.CATALOG.stream()
                .filter(item -> item.kind()
                        == BedwarsShop.Kind.TRACKER)
                .findFirst().orElseThrow();
        assertEquals(Material.COMPASS, tracker.icon());
        assertTrue(tracker.price() > 0);
        assertEquals("shop.tracker", tracker.nameKey());
    }

    @Test
    void ownerShopPriceOverridesTracker(@TempDir Path temp)
            throws Exception {
        Path shop = temp.resolve("shop.yml");
        Files.writeString(shop, """
                utility-category:
                  category-content:
                    tracker:
                      content-tiers:
                        tier1:
                          tier-settings:
                            cost: 5
                            currency: gold
                """);
        var prices = LegacyDefaults.shopPrices(shop.toFile());
        assertEquals(5, prices.get("TRACKER").cost());
        assertEquals(MatchRules.Currency.GOLD,
                prices.get("TRACKER").currency());
    }

    @Test
    void generatorHologramTierAndTimerMath() {
        // Master thresholds already used by tickGenerators.
        assertEquals(1, BedwarsEngine.generatorTier(0, true));
        assertEquals(1, BedwarsEngine.generatorTier(359, true));
        assertEquals(2, BedwarsEngine.generatorTier(360, true));
        assertEquals(3, BedwarsEngine.generatorTier(1080, true));
        assertEquals(1, BedwarsEngine.generatorTier(719, false));
        assertEquals(2, BedwarsEngine.generatorTier(720, false));
        assertEquals(3, BedwarsEngine.generatorTier(1440, false));
        // Timer counts down to the spawn second, never shows 0.
        assertEquals(30, BedwarsEngine.secondsUntilSpawn(0, 30));
        assertEquals(29, BedwarsEngine.secondsUntilSpawn(1, 30));
        assertEquals(1, BedwarsEngine.secondsUntilSpawn(29, 30));
        assertEquals(30, BedwarsEngine.secondsUntilSpawn(30, 30));
        assertEquals(0, BedwarsEngine.secondsUntilSpawn(10, 0));
    }

    @Test
    void hologramAndTrackerLangKeysExistInBothLanguages()
            throws Exception {
        for (String language : new String[] {"pt-BR", "en-US"}) {
            var stream = getClass().getClassLoader()
                    .getResourceAsStream("lang/" + language + ".yml");
            assertNotNull(stream, language);
            YamlConfiguration yaml;
            try (var reader = new InputStreamReader(stream,
                    StandardCharsets.UTF_8)) {
                yaml = YamlConfiguration.loadConfiguration(reader);
            }
            for (String key : new String[] {"shop.tracker",
                    "generator.tier", "generator.diamond",
                    "generator.emerald", "generator.timer"})
                assertNotNull(yaml.getString(key),
                        language + " " + key);
            assertTrue(yaml.getString("generator.tier")
                    .contains("{tier}"));
            assertTrue(yaml.getString("generator.timer")
                    .contains("{seconds}"));
        }
    }
}
