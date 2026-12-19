package rocha.minigames;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Marco 3 rules without a server: legacy arena parsing (master
 * format), team balancing, bed/elimination/winner cycle, duel
 * invite accept/decline/expire/close, shop payment exactness,
 * reward idempotency keys, generator upgrades and the
 * backup-before-migration copy. In-client proof (forms, tab,
 * nametag, sidebar, death/respawn, disconnect) stays a retest.
 */
class Marco3MatchTest {

    @Test
    void legacyArenaParsesMasterFormat() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("group", "Solo");
        yaml.set("display-name", "Ilhas Nevadas - Solo");
        yaml.set("minPlayers", 2);
        yaml.set("maxInTeam", 1);
        yaml.set("waiting.Loc", "0.5,51.0,0.5,0.0,0.0");
        yaml.set("spectator-loc", "0.5,51.0,0.5,0.0,0.0");
        yaml.set("y-kill-height", -25);
        yaml.set("max-build-y", 180);
        for (String team : List.of("red", "blue")) {
            String base = "Team." + team;
            yaml.set(base + ".Color", team.toUpperCase());
            yaml.set(base + ".Spawn", "10.5,0.0,10.5,90.0,0.0");
            yaml.set(base + ".Bed", "8.5,0.0,10.5,90.0,0.0");
            yaml.set(base + ".Shop", "12.5,0.0,8.5,0.0,0.0");
            yaml.set(base + ".Upgrade", "12.5,0.0,12.5,0.0,0.0");
            yaml.set(base + ".Iron", List.of("14.5,0.0,10.5,0,0"));
            yaml.set(base + ".Gold", List.of("14.5,0.0,10.5,0,0"));
        }
        yaml.set("generator.Diamond", List.of("0.5,0.0,20.5,0,0"));
        yaml.set("generator.Emerald", List.of("0.5,0.0,0.5,0,0"));
        ArenaDef def = ArenaDef.parse("snow_islands_solo",
                "snow_islands_solo", yaml);
        assertTrue(def.playable(), def.issues().toString());
        assertEquals(2, def.teams().size());
        assertEquals("red", def.teams().get(0).id());
        assertEquals(1, def.teams().get(0).iron().size());
        assertEquals(1, def.diamond().size());
        assertEquals(-25, def.yKillHeight());
        assertEquals(2, def.capacity());
    }

    @Test
    void incompleteArenaIsHonestNotPlayable() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("Team.red.Color", "RED");
        ArenaDef def = ArenaDef.parse("broken", "broken", yaml);
        assertFalse(def.playable());
        assertFalse(def.issues().isEmpty());
    }

    @Test
    void seededProfileArenasParsePlayable() throws Exception {
        // No generated arena: the seeded old defaults are the arenas.
        for (String id : List.of("snow_islands", "snow_islands_solo",
                "snow_islands_trios", "speedway")) {
            try (var in = getClass().getClassLoader()
                    .getResourceAsStream("defaults/bedwars1058/Arenas/"
                            + id + ".yml")) {
                assertTrue(in != null, id);
                YamlConfiguration yaml = YamlConfiguration
                        .loadConfiguration(new java.io.InputStreamReader(
                                in, java.nio.charset.StandardCharsets.UTF_8));
                ArenaDef def = ArenaDef.parse(id, id, yaml);
                assertTrue(def.playable(),
                        id + ": " + def.issues());
                assertFalse(def.teams().isEmpty(), id);
            }
        }
    }

    @Test
    void teamBalancingRespectsCapacity() {
        assertEquals(0, MatchRules.pickTeam(List.of(0, 0, 0, 0), 1));
        assertEquals(1, MatchRules.pickTeam(List.of(1, 0, 0, 0), 1));
        assertEquals(-1, MatchRules.pickTeam(List.of(1, 1), 1));
        assertEquals(1, MatchRules.pickTeam(List.of(2, 1, 2), 2));
        assertEquals(-1, MatchRules.pickTeam(List.of(2, 2), 2));
    }

    @Test
    void bedDeathEliminationAndWinnerCycle() {
        assertEquals(MatchRules.DeathOutcome.RESPAWN,
                MatchRules.deathOutcome(true));
        assertEquals(MatchRules.DeathOutcome.ELIMINATED,
                MatchRules.deathOutcome(false));
        var red = new MatchRules.TeamState(true, 1);
        var blueAliveNoBed = new MatchRules.TeamState(false, 1);
        var blueGone = new MatchRules.TeamState(false, 0);
        assertEquals(-2, MatchRules.winner(List.of(red,
                blueAliveNoBed)));
        assertEquals(0, MatchRules.winner(List.of(red, blueGone)));
        assertEquals(-1, MatchRules.winner(List.of(blueGone,
                blueGone)));
        // Timeout: bed standing beats bedless, tie is a draw.
        assertEquals(0, MatchRules.timeoutWinner(List.of(red,
                blueAliveNoBed)));
        assertEquals(-1, MatchRules.timeoutWinner(List.of(
                blueAliveNoBed, blueAliveNoBed)));
    }

    @Test
    void duelInviteAcceptDeclineExpireAndClose() {
        MatchRules.Invites invites = new MatchRules.Invites();
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID c = UUID.randomUUID();
        assertFalse(invites.send(a, a, 0, 1000), "self challenge");
        assertTrue(invites.send(a, b, 0, 1000));
        assertFalse(invites.send(c, b, 0, 1000),
                "one pending invite per target");
        // Close = decline.
        assertEquals(MatchRules.InviteAnswer.DECLINED,
                invites.answer(b, false, 10));
        assertEquals(MatchRules.InviteAnswer.NONE,
                invites.answer(b, true, 10));
        assertTrue(invites.send(a, b, 0, 1000));
        assertEquals(MatchRules.InviteAnswer.ACCEPTED,
                invites.answer(b, true, 999));
        assertTrue(invites.send(a, b, 0, 1000));
        assertEquals(MatchRules.InviteAnswer.EXPIRED,
                invites.answer(b, true, 1001),
                "late accept never starts a duel");
        assertTrue(invites.send(a, b, 0, 1000));
        assertEquals(1, invites.dropInvolving(a).size(),
                "disconnect drops the invite");
    }

    @Test
    void shopPaymentIsExactAndCatalogComplete() {
        assertTrue(MatchRules.canPay(4, 4));
        assertFalse(MatchRules.canPay(3, 4));
        assertFalse(MatchRules.canPay(10, -1));
        assertEquals(29, BedwarsShop.CATALOG.size());
        assertEquals(6, BedwarsShop.UPGRADES.size());
        for (var item : BedwarsShop.CATALOG)
            assertTrue(item.price() > 0, item.kind().name());
        for (var upgrade : BedwarsShop.UPGRADES) {
            assertTrue(upgrade.maxLevel() >= 1);
            assertEquals(-1, upgrade.cost(upgrade.maxLevel()));
            assertTrue(upgrade.cost(0) > 0);
        }
    }

    @Test
    void rewardKeysAreIdempotentPerMatch() {
        UUID player = UUID.randomUUID();
        assertEquals(MatchRules.bedwarsWinKey("m1", player),
                MatchRules.bedwarsWinKey("m1", player));
        assertNotEquals(MatchRules.bedwarsWinKey("m1", player),
                MatchRules.bedwarsWinKey("m2", player));
        assertNotEquals(MatchRules.bedwarsBedKey("m1", player, "red"),
                MatchRules.bedwarsBedKey("m1", player, "blue"));
        assertEquals(MatchRules.duelWinKey("d1", player),
                MatchRules.duelWinKey("d1", player));
        assertNotEquals(MatchRules.duelWinKey("d1", player),
                MatchRules.bedwarsWinKey("d1", player));
    }

    @Test
    void generatorUpgradesOnlySpeedUp() {
        assertEquals(8, MatchRules.generatorIntervalSeconds(8, 0));
        assertTrue(MatchRules.generatorIntervalSeconds(8, 2) < 8);
        assertEquals(1, MatchRules.generatorIntervalSeconds(2, 9));
        assertEquals(1, MatchRules.generatorIntervalSeconds(0, 0));
    }

    @Test
    void migrationBackupCopiesOnceAndKeepsOriginal(
            @TempDir Path temp) throws Exception {
        File data = temp.resolve("data").toFile();
        Path legacy = temp.resolve("BedWars1058/Arenas");
        Files.createDirectories(legacy);
        Path arena = legacy.resolve("snow_islands_solo.yml");
        Files.writeString(arena, "group: Solo\n");
        var first = MigrationBackup.backupOnce(data,
                "legacy-before-marco3", List.of(arena.toFile()));
        assertFalse(first.alreadyDone());
        assertEquals(1, first.copied().size());
        assertTrue(Files.exists(arena), "original intact");
        Path copy = first.folder().toPath()
                .resolve("Arenas/snow_islands_solo.yml");
        assertEquals("group: Solo\n", Files.readString(copy));
        var second = MigrationBackup.backupOnce(data,
                "legacy-before-marco3", List.of(arena.toFile()));
        assertTrue(second.alreadyDone(), "no double copy");
        MigrationBackup.writeReport(data,
                List.of("Arena migrada", "shop nao importado"));
        assertTrue(Files.readString(data.toPath()
                .resolve("migration-report.txt"))
                .contains("shop nao importado"));
    }

    @Test
    void teamNamesBothLanguages() {
        assertEquals("Vermelho", ArenaDef.teamName("red", true));
        assertEquals("Red", ArenaDef.teamName("red", false));
        assertEquals("Ciano", ArenaDef.teamName("aqua", true));
    }
}
