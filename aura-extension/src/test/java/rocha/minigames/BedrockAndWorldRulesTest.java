package rocha.minigames;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import rocha.aura.api.presence.SidebarContent;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Bedrock sidebar chips, reference world gamerules and shop
 * tooltip wrapping. Exact strings/glyphs come from the owner's
 * BedrockSidebarHud; rule lists from ArenaConfig,
 * HungerWeatherSpawn, RochaMinigamesModule and
 * FfaMinigamesModule in the reference engine.
 */
class BedrockAndWorldRulesTest {

    @Test
    void bedrockObjectiveAndLobbyLineAreExact() {
        assertEquals("rocha.bedwars/ui",
                BedrockSidebar.OBJECTIVE_DISPLAY);
        assertEquals(List.of("§f\uE28C §fNivel §a7"),
                BedrockSidebar.lobby(7));
    }

    @Test
    void bedrockWaitingLinesAreExact() {
        assertEquals(List.of("§f3/8", "§eAguardando jogadores"),
                BedrockSidebar.waiting(3, 8));
    }

    @Test
    void bedrockMatchLinesAreExactWithBedGlyphRow() {
        List<BedrockSidebar.TeamBed> teams = List.of(
                new BedrockSidebar.TeamBed("RED", true),
                new BedrockSidebar.TeamBed("BLUE", false),
                new BedrockSidebar.TeamBed("GREEN", true),
                new BedrockSidebar.TeamBed("YELLOW", false));
        assertEquals(List.of(
                "§e\uE284 §f5",
                "§f\uE2DC §f\uE2D3 §f\uE2D6 §f\uE2DF",
                "§e\uE282 §f4:05",
                "§c■"),
                BedrockSidebar.match(5, teams, "4:05", "RED",
                        false));
    }

    @Test
    void everyBedGlyphMatchesTheReferenceTable() {
        // intact / broken, exactly as specified.
        assertEquals("\uE2D0", BedrockSidebar.bedGlyph("AQUA", false));
        assertEquals("\uE2D1", BedrockSidebar.bedGlyph("AQUA", true));
        assertEquals("\uE2D2", BedrockSidebar.bedGlyph("BLUE", false));
        assertEquals("\uE2D3", BedrockSidebar.bedGlyph("BLUE", true));
        for (String white : List.of("WHITE", "GRAY", "DARK_GRAY")) {
            assertEquals("\uE2D4",
                    BedrockSidebar.bedGlyph(white, false), white);
            assertEquals("\uE2D5",
                    BedrockSidebar.bedGlyph(white, true), white);
        }
        assertEquals("\uE2D6", BedrockSidebar.bedGlyph("GREEN", false));
        assertEquals("\uE2D7", BedrockSidebar.bedGlyph("GREEN", true));
        assertEquals("\uE2D6",
                BedrockSidebar.bedGlyph("DARK_GREEN", false));
        assertEquals("\uE2D8", BedrockSidebar.bedGlyph("PINK", false));
        assertEquals("\uE2D9", BedrockSidebar.bedGlyph("PINK", true));
        assertEquals("\uE2DC", BedrockSidebar.bedGlyph("RED", false));
        assertEquals("\uE2DD", BedrockSidebar.bedGlyph("RED", true));
        assertEquals("\uE2DE", BedrockSidebar.bedGlyph("YELLOW", false));
        assertEquals("\uE2DF", BedrockSidebar.bedGlyph("YELLOW", true));
    }

    @Test
    void teamSquareSpectatorAndNoTeamColors() {
        List<BedrockSidebar.TeamBed> teams = List.of(
                new BedrockSidebar.TeamBed("GRAY", true));
        assertEquals("§7■", BedrockSidebar.match(
                0, teams, "0:10", "RED", true).get(3));
        assertEquals("§e■", BedrockSidebar.match(
                0, teams, "0:10", null, false).get(3));
        assertEquals("§7■", BedrockSidebar.match(
                0, teams, "0:10", "GRAY", false).get(3));
        assertEquals("§8■", BedrockSidebar.match(
                0, teams, "0:10", "DARK_GRAY", false).get(3));
        assertEquals("§2■", BedrockSidebar.match(
                0, teams, "0:10", "DARK_GREEN", false).get(3));
        assertEquals("§b■", BedrockSidebar.match(
                0, teams, "0:10", "AQUA", false).get(3));
    }

    @Test
    void bedrockLinesTravelBesideUnchangedJavaLines() {
        List<String> java = List.of("&7Java line");
        List<String> bedrock = BedrockSidebar.lobby(3);
        SidebarContent content = SidebarContent.of(
                "&eBED WARS", "&eBED WARS", java, java)
                .withBedrockLines(bedrock, bedrock);
        assertEquals(java, content.lines(true));
        assertEquals(bedrock, content.bedrockLines(true));
        assertEquals(bedrock, content.bedrockLines(false));
    }

    private static Map<String, String> asMap(
            List<WorldRules.Rule> rules) {
        return rules.stream().collect(Collectors.toMap(
                WorldRules.Rule::name, WorldRules.Rule::value));
    }

    @Test
    void arenaRulesDefaultToTheReferenceList() {
        Map<String, String> rules = asMap(WorldRules.rulesFor(
                WorldRules.Kind.ARENA, List.of()));
        // ArenaConfig game-rules defaults.
        assertEquals("false", rules.get("doDaylightCycle"));
        assertEquals("false", rules.get("announceAdvancements"));
        assertEquals("false", rules.get("doInsomnia"));
        assertEquals("true", rules.get("doImmediateRespawn"));
        assertEquals("false", rules.get("doWeatherCycle"));
        assertEquals("false", rules.get("doFireTick"));
        assertEquals("0", rules.get("randomTickSpeed"));
        // HungerWeatherSpawn mob block, stated as a gamerule.
        assertEquals("false", rules.get("doMobSpawning"));
    }

    @Test
    void ownerArenaRulesReplaceDefaultsAndWin() {
        Map<String, String> rules = asMap(WorldRules.rulesFor(
                WorldRules.Kind.ARENA,
                List.of("doMobSpawning:true",
                        "doImmediateRespawn:false",
                        "malformed", ":true", "doFireTick:")));
        assertEquals("true", rules.get("doMobSpawning"));
        assertEquals("false", rules.get("doImmediateRespawn"));
        // Profile layer still freezes day/weather.
        assertEquals("false", rules.get("doDaylightCycle"));
        assertEquals("false", rules.get("doWeatherCycle"));
    }

    @Test
    void lobbyAndMinigamesRulesMatchTheReference() {
        Map<String, String> lobby = asMap(WorldRules.rulesFor(
                WorldRules.Kind.LOBBY, List.of()));
        assertEquals("false", lobby.get("doMobSpawning"));
        assertEquals("false", lobby.get("doDaylightCycle"));
        assertEquals("false", lobby.get("doFireTick"));
        assertEquals("0", lobby.get("randomTickSpeed"));
        assertEquals(1000L,
                WorldRules.timeFor(WorldRules.Kind.LOBBY));

        Map<String, String> minigames = asMap(WorldRules.rulesFor(
                WorldRules.Kind.MINIGAMES, List.of()));
        assertEquals("true", minigames.get("doImmediateRespawn"));
        assertEquals("false", minigames.get("doMobSpawning"));
        assertEquals("false", minigames.get("doDaylightCycle"));
        assertEquals("false", minigames.get("doWeatherCycle"));
        assertEquals(6000L,
                WorldRules.timeFor(WorldRules.Kind.MINIGAMES));
        assertEquals(6000L,
                WorldRules.timeFor(WorldRules.Kind.ARENA));
    }

    @Test
    void gameRuleConstantNamesResolve() {
        assertEquals("DO_DAYLIGHT_CYCLE",
                WorldRules.constantName("doDaylightCycle"));
        assertEquals("DO_MOB_SPAWNING",
                WorldRules.constantName("doMobSpawning"));
        assertEquals("DO_IMMEDIATE_RESPAWN",
                WorldRules.constantName("doImmediateRespawn"));
        assertEquals("RANDOM_TICK_SPEED",
                WorldRules.constantName("randomTickSpeed"));
        assertEquals("ANNOUNCE_ADVANCEMENTS",
                WorldRules.constantName("announceAdvancements"));
    }

    @Test
    void arenaDefReadsGameRulesFromItsYaml() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("game-rules", List.of(
                "doDaylightCycle:false", "doImmediateRespawn:true"));
        ArenaDef def = ArenaDef.parse("arena", "arena", yaml);
        assertEquals(List.of("doDaylightCycle:false",
                "doImmediateRespawn:true"), def.gameRules());
    }

    @Test
    void shopLoreWrapsToShortLinesKeepingColor() {
        List<String> wrapped = BedwarsShop.wrapLore(List.of(
                "§cVocê não tem o suficiente de Esmeraldas!",
                "§bClique + shift para tirar da Compra Rápida",
                "",
                "§7Preço: §f4 Esmeraldas"));
        for (String line : wrapped)
            assertTrue(BedwarsShop.visibleLength(line)
                    <= BedwarsShop.LORE_WIDTH, line);
        // Continuation lines keep the active color.
        assertTrue(wrapped.get(1).startsWith("§c"), wrapped.toString());
        assertTrue(wrapped.contains(""), wrapped.toString());
        // Short lines pass through unchanged.
        assertEquals("§7Preço: §f4 Esmeraldas",
                wrapped.get(wrapped.size() - 1));
        // No word is lost.
        String joined = String.join(" ", wrapped)
                .replaceAll("§.", "").replaceAll("\\s+", " ");
        assertTrue(joined.contains(
                "Você não tem o suficiente de Esmeraldas!"), joined);
        assertTrue(joined.contains(
                "Clique + shift para tirar da Compra Rápida"), joined);
    }

    @Test
    void upgradeDescriptionWrapsShort() {
        List<String> wrapped = BedwarsShop.wrapLine(
                "§7Os inimigos irão receber fadiga I ao entrar");
        assertTrue(wrapped.size() > 1, wrapped.toString());
        for (String line : wrapped) {
            assertTrue(BedwarsShop.visibleLength(line)
                    <= BedwarsShop.LORE_WIDTH, line);
            assertTrue(line.startsWith("§7"), line);
        }
    }
}
