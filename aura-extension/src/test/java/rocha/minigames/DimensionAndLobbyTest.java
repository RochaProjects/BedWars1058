package rocha.minigames;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2026-12-20 server report: existing dimensions under
 * world/dimensions/minecraft/ were not recognized, member/OP
 * commands were trapped in lobby2, lobby items did nothing and
 * installed default NPCs kept legacy broken actions.
 */
class DimensionAndLobbyTest {

    @Test
    void levelRootNormalizesDimensionFolder() {
        assertEquals(Path.of("/srv/world"), Worlds.levelRootOf(
                Path.of("/srv/world/dimensions/minecraft/overworld")));
        assertEquals(Path.of("/srv/world"),
                Worlds.levelRootOf(Path.of("/srv/world")));
        // Arena folder resolves inside the existing dimension,
        // never nested under another dimension folder.
        assertEquals(Path.of(
                "/srv/world/dimensions/minecraft/snow_islands_solo"),
                ProfileWorlds.folder(Path.of("/srv"),
                        Path.of("/srv/world/dimensions/minecraft/overworld"),
                        "snow_islands_solo"));
    }

    @Test
    void dimensionIdsNormalize() {
        assertEquals("lobby2", Worlds.pathOf("minecraft:lobby2"));
        assertEquals("lobby2", Worlds.pathOf(" lobby2 "));
        assertEquals("minecraft:lobby2", Worlds.idOf("lobby2"));
        assertEquals("minecraft:lobby2",
                Worlds.idOf("minecraft:lobby2"));
    }

    @Test
    void memberNavigationCommandsAllowedInProfile() {
        List<String> allowed = RochaMinigamesExtension.allowedCommands();
        for (String label : List.of("minigames", "mundos", "mundo",
                "worlds", "spawn", "lobby", "menu", "gui", "sair",
                "stats", "entrar", "bedwars"))
            assertTrue(allowed.contains(label), label);
    }

    @Test
    void defaultNpcCommandsAreCurrentAndStaleKnown() {
        assertEquals("minigames bedwars",
                DefaultNpcs.COMMAND_BY_ID.get("bedwars"));
        assertEquals("minigames macepvp",
                DefaultNpcs.COMMAND_BY_ID.get("macepvp"));
        assertEquals("minigames axepvp",
                DefaultNpcs.COMMAND_BY_ID.get("axepvp"));
        assertEquals("minigames nodebuff",
                DefaultNpcs.COMMAND_BY_ID.get("nodebuff"));
        assertEquals("minigames mundos", DefaultNpcs.COMMAND_BY_ID
                .get("model_npc_hive_region"));
        assertTrue(DefaultNpcs.STALE_BY_ID.get("macepvp")
                .contains("rmg modo mace_pvp"));
        assertTrue(DefaultNpcs.STALE_BY_ID.get("bedwars")
                .contains("bedwars"));
        assertTrue(DefaultNpcs.STALE_BY_ID
                .get("model_npc_hive_region").contains("gui mundos"));
        for (var def : DefaultNpcs.definitions())
            assertEquals(DefaultNpcs.COMMAND_BY_ID.get(def.id()),
                    def.clickCommand(), def.id());
    }
}
