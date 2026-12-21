package rocha.minigames;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Parity with the existing BedWars project (shop.yml,
 * upgrades2.yml, archive menus/sidebar): slots, categories,
 * quick-buy, prices, upgrades/traps/dragon and tower layout.
 */
class BedwarsOriginalParityTest {

    @Test
    void shopCategoriesAndContentsUseOriginalSlots() {
        assertEquals(7, BedwarsShop.CATEGORIES.size());
        for (int i = 0; i < 7; i++)
            assertEquals(i + 1, BedwarsShop.CATEGORIES.get(i).slot());
        assertEquals(36, BedwarsShop.CATALOG.size());
        Set<String> seen = new HashSet<>();
        for (var item : BedwarsShop.CATALOG)
            assertTrue(seen.add(item.category() + ":" + item.slot()),
                    "duplicate slot " + item.id());
        assertSlot("wool", 19);
        assertSlot("obsidian", 25);
        assertSlot("chainmail-armor", 19);
        assertSlot("shears", 19);
        assertSlot("arrows", 19);
        assertSlot("bow3", 22);
        assertSlot("speed-potion", 19);
        assertSlot("golden-apple", 19);
        assertSlot("bedbug", 20);
        assertSlot("dream-defender", 21);
        assertSlot("bridge-egg", 28);
        assertSlot("tower", 31);
        assertSlot("tracker", 32);
        // Armor display icons are boots, as in shop.yml.
        assertEquals(Material.CHAINMAIL_BOOTS, byId("chainmail-armor").icon());
        assertEquals(Material.IRON_BOOTS, byId("iron-armor").icon());
        assertEquals(Material.DIAMOND_BOOTS, byId("diamond-armor").icon());
    }

    private BedwarsShop.ShopItem byId(String id) {
        return BedwarsShop.CATALOG.stream()
                .filter(item -> item.id().equals(id)).findFirst()
                .orElseThrow();
    }

    private void assertSlot(String id, int slot) {
        assertEquals(slot, byId(id).slot(), id);
    }

    @Test
    void originalPricesAndMissingItemsAreBack() {
        assertPrice("bedbug", 40, MatchRules.Currency.IRON);
        assertPrice("dream-defender", 120, MatchRules.Currency.IRON);
        assertPrice("bridge-egg", 3, MatchRules.Currency.EMERALD);
        assertPrice("tower", 24, MatchRules.Currency.IRON);
        assertPrice("bow", 12, MatchRules.Currency.GOLD);
        assertPrice("bow2", 24, MatchRules.Currency.GOLD);
        assertPrice("bow3", 6, MatchRules.Currency.EMERALD);
        assertPrice("arrows", 2, MatchRules.Currency.GOLD);
        assertEquals(8, byId("arrows").amount());
        assertPrice("speed-potion", 1, MatchRules.Currency.EMERALD);
        assertPrice("invisibility-potion", 2,
                MatchRules.Currency.EMERALD);
        assertPrice("chainmail-armor", 40, MatchRules.Currency.IRON);
        assertPrice("iron-armor", 12, MatchRules.Currency.GOLD);
        assertPrice("diamond-armor", 6, MatchRules.Currency.EMERALD);
    }

    private void assertPrice(String id, int price,
                             MatchRules.Currency currency) {
        assertEquals(price, byId(id).price(), id);
        assertEquals(currency, byId(id).currency(), id);
    }

    @Test
    void quickBuyDefaultsMatchShopYml() {
        assertEquals(21, BedwarsShop.QUICK_SLOTS.length);
        assertEquals("wool", BedwarsShop.QUICK_DEFAULTS.get(19));
        assertEquals("stone-sword",
                BedwarsShop.QUICK_DEFAULTS.get(20));
        assertEquals("chainmail-armor",
                BedwarsShop.QUICK_DEFAULTS.get(21));
        assertEquals("bow", BedwarsShop.QUICK_DEFAULTS.get(23));
        assertEquals("tnt", BedwarsShop.QUICK_DEFAULTS.get(25));
        assertEquals("iron-armor",
                BedwarsShop.QUICK_DEFAULTS.get(30));
        assertEquals("water-bucket",
                BedwarsShop.QUICK_DEFAULTS.get(34));
        for (String id : BedwarsShop.QUICK_DEFAULTS.values())
            assertNotNull(byId(id), id);
    }

    @Test
    void upgradesTrapsAndDragonUseOriginalSlotsAndCosts() {
        assertEquals(6, BedwarsShop.UPGRADES.size());
        List<Integer> slots = BedwarsShop.UPGRADES.stream()
                .map(BedwarsShop.UpgradeDef::slot).toList();
        assertEquals(List.of(10, 11, 12, 13, 14, 15), slots);
        var dragon = BedwarsShop.UPGRADES.get(5);
        assertEquals(BedwarsShop.Upgrade.DRAGON, dragon.upgrade());
        assertEquals(5, dragon.cost(0));
        assertEquals(4, BedwarsShop.Trap.values().length);
        assertEquals(10, BedwarsShop.Trap.BLINDNESS.slot);
        assertEquals(13, BedwarsShop.Trap.MINER_FATIGUE.slot);
    }

    @Test
    void seededShopAndUpgradesFilesParseOriginalValues()
            throws Exception {
        File shop = new File(getClass().getClassLoader()
                .getResource("defaults/bedwars1058/shop.yml").toURI());
        var prices = LegacyDefaults.shopPrices(shop);
        assertEquals(40, prices.get("BEDBUG").cost());
        assertEquals(120, prices.get("DREAM_DEFENDER").cost());
        assertEquals(3, prices.get("BRIDGE_EGG").cost());
        assertEquals(24, prices.get("TOWER").cost());
        assertEquals(24, prices.get("BOW2").cost());
        assertEquals(6, prices.get("BOW3").cost());
        // Tool tiers 2-4 from content-tiers.
        assertEquals(10, prices.get("PICKAXE_2").cost());
        assertEquals(3, prices.get("PICKAXE_3").cost());
        assertEquals(MatchRules.Currency.GOLD,
                prices.get("PICKAXE_3").currency());
        assertEquals(6, prices.get("AXE_4").cost());

        File upgrades = new File(getClass().getClassLoader()
                .getResource("defaults/bedwars1058/upgrades2.yml")
                .toURI());
        var costs = LegacyDefaults.upgradeCosts(upgrades);
        assertArrayEquals(new int[] {5}, costs.get("DRAGON"));
        assertArrayEquals(new int[] {2, 4}, costs.get("SHARPNESS"));
        var traps = LegacyDefaults.trapSettings(upgrades);
        assertEquals(1, traps.startPrice());
        assertEquals(1, traps.increment());
        assertEquals(3, traps.limit());
    }

    @Test
    void towerLayoutIsTheOriginalNorthTower() {
        assertEquals(110, TowerLayout.NORTH.length);
        long ladders = java.util.Arrays.stream(TowerLayout.NORTH)
                .filter(rel -> rel[3] == 1).count();
        assertEquals(6, ladders);
        assertArrayEquals(new int[] {1, 2},
                TowerLayout.rotate(1, 2,
                        org.bukkit.block.BlockFace.NORTH));
        assertArrayEquals(new int[] {-1, -2},
                TowerLayout.rotate(1, 2,
                        org.bukkit.block.BlockFace.SOUTH));
    }

    @Test
    void sidebarTeamColorsMatchOriginalCodes() {
        assertEquals("&c", BedwarsEngine.teamColorCode("RED"));
        assertEquals("&9", BedwarsEngine.teamColorCode("BLUE"));
        assertEquals("&a", BedwarsEngine.teamColorCode("GREEN"));
        assertEquals("&e", BedwarsEngine.teamColorCode("YELLOW"));
        assertEquals("&b", BedwarsEngine.teamColorCode("AQUA"));
        assertEquals("&f", BedwarsEngine.teamColorCode("WHITE"));
        assertEquals("&d", BedwarsEngine.teamColorCode("PINK"));
        assertEquals("&8", BedwarsEngine.teamColorCode("GRAY"));
    }
}
