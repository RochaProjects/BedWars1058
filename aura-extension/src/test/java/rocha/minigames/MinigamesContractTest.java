package rocha.minigames;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests that run without a server: descriptor/catalog shape,
 * PT/EN parity, legacy migration parsing, level curve and the
 * idempotent reward key. In-client proof (tab/nametag/barra visual,
 * morte/respawn, desconectar) stays a server retest, honestly.
 */
class MinigamesContractTest {

    @Test
    void descriptorMatchesLiteCatalogRow() throws Exception {
        Properties props = new Properties();
        try (InputStream in = getClass().getClassLoader()
                .getResourceAsStream("aura-extension.properties")) {
            assertNotNull(in, "descriptor missing");
            props.load(in);
        }
        assertEquals("rocha-minigames", props.getProperty("id"));
        assertEquals("rocha.minigames.RochaMinigamesExtension",
                props.getProperty("main"));
        assertEquals("2.2.4", props.getProperty("version"));
        assertNotNull(Class.forName(props.getProperty("main")));
        // One format only: no standalone plugin load path in the jar.
        assertNull(getClass().getClassLoader()
                .getResource("plugin.yml"));
        assertNull(getClass().getClassLoader()
                .getResource("aura-embedded-plugin.properties"));
    }

    @Test
    void portugueseAndEnglishKeysMatch() throws Exception {
        Set<String> pt = keys("lang/pt-BR.yml");
        Set<String> en = keys("lang/en-US.yml");
        assertFalse(pt.isEmpty());
        assertEquals(pt, en, "PT/EN key sets diverge");
    }

    private Set<String> keys(String path) throws Exception {
        try (InputStream in = getClass().getClassLoader()
                .getResourceAsStream(path)) {
            assertNotNull(in, path);
            YamlConfiguration config = YamlConfiguration
                    .loadConfiguration(new InputStreamReader(in,
                            StandardCharsets.UTF_8));
            Set<String> keys = new TreeSet<>();
            for (String key : config.getKeys(true))
                if (!config.isConfigurationSection(key)) keys.add(key);
            return keys;
        }
    }

    @Test
    void legacyLobbyLocParses() {
        var point = MinigamesConfig.parseLobbyLoc(
                "2.5,64.0,28.0,178.0,0.0,lobby2");
        assertNotNull(point);
        assertEquals(64.0, point.y());
        assertEquals("lobby2", MinigamesConfig.lobbyLocWorld(
                "2.5,64.0,28.0,178.0,0.0,lobby2"));
        assertNull(MinigamesConfig.parseLobbyLoc("lixo"));
        assertNull(MinigamesConfig.parseLobbyLoc(null));
    }

    @Test
    void levelCurveNeverLosesXp() {
        // Old levels.yml rankup costs.
        assertEquals(1000, PlayerDataStore.nextLevelCost(1));
        assertEquals(2000, PlayerDataStore.nextLevelCost(2));
        assertEquals(5000, PlayerDataStore.nextLevelCost(9));
        int[] leveled = PlayerDataStore.applyLevelXp(1, 990, 25);
        assertEquals(2, leveled[0]);
        assertEquals(15, leveled[1]);
        int[] multi = PlayerDataStore.applyLevelXp(1, 0, 10000);
        assertTrue(multi[0] > 2);
        assertTrue(multi[1] >= 0
                && multi[1] < PlayerDataStore.nextLevelCost(multi[0]));
        int[] none = PlayerDataStore.applyLevelXp(3, 40, 0);
        assertEquals(3, none[0]);
        assertEquals(40, none[1]);
    }

    @Test
    void killRewardKeyIsUniquePerVictimDeath() {
        UUID victim = UUID.randomUUID();
        String first = PlayerDataStore.killRewardKey(victim, 1);
        String second = PlayerDataStore.killRewardKey(victim, 2);
        assertFalse(first.equals(second));
        assertEquals(first, PlayerDataStore.killRewardKey(victim, 1),
                "same death retried must pay once (DUPLICATE)");
    }

    @Test
    void modeAliasesNormalize() {
        assertEquals("macepvp", MinigameModes.normalize("Mace_PvP"));
        assertEquals("bedwars", MinigameModes.normalize(" bed-wars "));
        assertEquals("", MinigameModes.normalize(null));
    }

    @Test
    void boundsContainArenaOnly() {
        var bounds = new MinigamesConfig.Bounds(-63, -2, -71,
                195, 129, 187);
        assertTrue(bounds.contains(66, 5, 58));
        assertFalse(bounds.contains(500, 5, 58));
        assertFalse(bounds.contains(66, -2, 58));
    }
}
