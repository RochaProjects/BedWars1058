package rocha.minigames;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Restored old profile, without a server: world-pack layout and
 * zip-slip, invented-platform file signature, default NPC
 * definitions/destinations, seeded defaults, imported shop prices
 * and old catalog values. Download failure, first boot and NPC
 * rendering stay a server/client retest, honestly.
 */
class RestoredProfileTest {

    @Test
    void profileWorldListIsTheOldOne() {
        assertEquals(List.of("lobby2", "minigames", "snow_islands",
                "snow_islands_solo", "snow_islands_trios", "speedway"),
                ProfileWorlds.PROFILE_WORLDS);
        assertEquals("bedwars_profile_worlds", ProfileWorlds.ASSET_KEY);
    }

    @Test
    void packEntryLayoutsParse() {
        assertEquals("lobby2", ProfileWorlds.parseEntry(
                "world/dimensions/minecraft/lobby2/region/r.0.0.mca")[0]);
        assertEquals("region/r.0.0.mca", ProfileWorlds.parseEntry(
                "world/dimensions/minecraft/lobby2/region/r.0.0.mca")[1]);
        assertEquals("minigames", ProfileWorlds.parseEntry(
                "minigames/region/r.0.0.mca")[0]);
        assertNull(ProfileWorlds.parseEntry("world/level.dat"));
        assertNull(ProfileWorlds.parseEntry("../evil/region/x.mca"));
    }

    @Test
    void destinationFolderLayouts() {
        Path container = Path.of("/srv");
        assertEquals(Path.of("/srv/world/dimensions/minecraft/lobby2"),
                ProfileWorlds.folder(container,
                        Path.of("/srv/world"), "lobby2"));
        assertEquals(Path.of("/srv/lobby2"),
                ProfileWorlds.folder(container, null, "lobby2"));
    }

    @Test
    void extractPackOnlyWantedAndBlocksZipSlip(@TempDir Path temp)
            throws Exception {
        Path pack = temp.resolve("pack.zip");
        try (ZipOutputStream zip = new ZipOutputStream(
                Files.newOutputStream(pack))) {
            entry(zip, "world/dimensions/minecraft/lobby2/region/r.0.0.mca",
                    "lobby");
            entry(zip, "world/dimensions/minecraft/minigames/region/r.0.0.mca",
                    "ffa");
            entry(zip, "world/dimensions/minecraft/speedway/region/r.0.0.mca",
                    "speed");
        }
        Path staging = temp.resolve("staging");
        Set<String> extracted = ProfileWorlds.extractPack(pack, staging,
                Set.of("lobby2", "minigames"));
        assertEquals(Set.of("lobby2", "minigames"), extracted);
        assertTrue(Files.isRegularFile(staging.resolve(
                "lobby2/region/r.0.0.mca")));
        assertFalse(Files.exists(staging.resolve("speedway")),
                "only missing/wanted worlds are extracted");

        Path evil = temp.resolve("evil.zip");
        try (ZipOutputStream zip = new ZipOutputStream(
                Files.newOutputStream(evil))) {
            entry(zip, "world/dimensions/minecraft/lobby2/../../evil.txt",
                    "x");
        }
        assertThrows(Exception.class, () -> ProfileWorlds.extractPack(
                evil, temp.resolve("staging2"), Set.of("lobby2")));
        assertFalse(Files.exists(temp.resolve("evil.txt")));
    }

    private void entry(ZipOutputStream zip, String name, String body)
            throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    @Test
    void inventedPlatformFileSignatureIsStrict(@TempDir Path temp)
            throws Exception {
        Path invented = temp.resolve("lobby2");
        Files.createDirectories(invented.resolve("region"));
        Files.writeString(invented.resolve("region/r.0.0.mca"), "x");
        assertTrue(ProfileWorlds.inventedFileSignature(invented));

        Path marked = temp.resolve("marked");
        Files.createDirectories(marked.resolve("region"));
        Files.writeString(marked.resolve("region/r.0.0.mca"), "x");
        Files.writeString(marked.resolve(ProfileWorlds.MARKER), "1");
        assertFalse(ProfileWorlds.inventedFileSignature(marked),
                "marker = real profile world, never replaced");

        Path owner = temp.resolve("owner");
        Files.createDirectories(owner.resolve("region"));
        Files.createDirectories(owner.resolve("playerdata"));
        Files.writeString(owner.resolve("region/r.0.0.mca"), "x");
        Files.writeString(owner.resolve(
                "playerdata/" + UUID.randomUUID() + ".dat"), "x");
        assertFalse(ProfileWorlds.inventedFileSignature(owner),
                "player data = owner world, preserved");

        Path built = temp.resolve("built");
        Files.createDirectories(built.resolve("region"));
        Files.writeString(built.resolve("region/r.0.0.mca"), "x");
        Files.writeString(built.resolve("region/r.5.5.mca"), "x");
        assertFalse(ProfileWorlds.inventedFileSignature(built),
                "far regions = owner building, preserved");
    }

    @Test
    void defaultNpcsAreTheOldFiveWithRealDestinations() {
        var definitions = DefaultNpcs.definitions();
        assertEquals(5, definitions.size(), definitions.toString());
        var byCommand = new java.util.HashMap<String, String>();
        for (var def : definitions) {
            assertEquals("lobby2", def.world(), def.id());
            byCommand.put(def.clickCommand(), def.id());
        }
        assertTrue(byCommand.containsKey("minigames bedwars"));
        assertTrue(byCommand.containsKey("minigames macepvp"));
        assertTrue(byCommand.containsKey("minigames axepvp"));
        assertTrue(byCommand.containsKey("minigames nodebuff"));
        assertTrue(byCommand.keySet().stream()
                        .anyMatch(command -> command.contains("mundos")),
                byCommand.toString());
        var bedwars = definitions.stream()
                .filter(def -> def.clickCommand()
                        .equals("minigames bedwars"))
                .findFirst().orElseThrow();
        assertEquals(0.5, bedwars.x());
        assertEquals(1.0, bedwars.y());
        assertEquals(11.5, bedwars.z());
        assertEquals(180f, bedwars.yaw());
        assertFalse(bedwars.textureUrl().isBlank(), "old skin kept");
        var mundos = definitions.stream()
                .filter(def -> !def.modelEntityId().isBlank())
                .findFirst().orElseThrow();
        assertEquals("aura:npc_hive_region", mundos.modelEntityId());
    }

    @Test
    void seededDefaultsExistInJar() {
        for (String resource : LegacyDefaults.RESOURCES)
            assertNotNull(getClass().getClassLoader()
                    .getResourceAsStream(resource), resource);
    }

    @Test
    void customShopPriceAndUpgradeCostsImport(@TempDir Path temp)
            throws Exception {
        File shop = temp.resolve("shop.yml").toFile();
        Files.writeString(shop.toPath(), """
                blocks-category:
                  category-content:
                    wool:
                      content-tiers:
                        tier1:
                          tier-settings:
                            cost: 7
                            currency: iron
                """);
        var prices = LegacyDefaults.shopPrices(shop);
        assertEquals(7, prices.get("WOOL").cost());
        File upgrades = temp.resolve("upgrades2.yml").toFile();
        Files.writeString(upgrades.toPath(), """
                upgrade-swords:
                  tier-1:
                    cost: 3
                  tier-2:
                    cost: 5
                """);
        var costs = LegacyDefaults.upgradeCosts(upgrades);
        assertEquals(3, costs.get("SHARPNESS")[0]);
        assertEquals(5, costs.get("SHARPNESS")[1]);
    }

    @Test
    void oldCatalogPricesRestored() {
        var byKind = new java.util.HashMap<String, Integer>();
        for (var item : BedwarsShop.CATALOG)
            byKind.put(item.kind().name(), item.price());
        assertEquals(10, byKind.get("KNOCKBACK_STICK"));
        assertEquals(4, byKind.get("WATER_BUCKET"));
        assertEquals(12, byKind.get("CLAY"));
        assertEquals(12, byKind.get("GLASS"));
        assertEquals(2, byKind.get("INVISIBILITY_POTION"));
        var sharpness = BedwarsShop.UPGRADES.stream()
                .filter(def -> def.upgrade()
                        == BedwarsShop.Upgrade.SHARPNESS)
                .findFirst().orElseThrow();
        assertEquals(2, sharpness.cost(0));
        assertEquals(4, sharpness.cost(1));
    }

    @Test
    void groupsAndDuelKitsNormalize() {
        assertEquals("doubles", BedwarsEngine.groupKey("Duplas"));
        assertEquals("doubles", BedwarsEngine.groupKey("Doubles"));
        assertEquals("solo", BedwarsEngine.groupKey("Solo"));
        assertEquals("trios", BedwarsEngine.groupKey("Trios"));
        assertEquals("nodebuff", DuelEngine.normalizeKit("nodebuff"));
        assertEquals("axe_pvp", DuelEngine.normalizeKit("axepvp"));
        assertEquals("mace_pvp", DuelEngine.normalizeKit(null));
    }

    @Test
    void duelInviteCarriesKitMode() {
        MatchRules.Invites invites = new MatchRules.Invites();
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        assertTrue(invites.send(a, b, 0, 1000, "axe_pvp"));
        assertEquals("axe_pvp", invites.peek(b, 10).kitMode());
    }
}
