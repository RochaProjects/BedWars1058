package rocha.minigames;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Group entry draw (2.2.3): Solo has two maps (Ilhas Nevadas Solo
 * and Speedway) and entering Solo must draw uniformly between the
 * maps with a free slot instead of always landing on the first map
 * in config order. One map full/busy/unavailable drops out and the
 * other takes the player; none available means no draw (the engine
 * queues with the honest group-queued message). Duplas/Trios maps
 * never leak into a Solo draw.
 */
class SoloArenaDrawTest {

    private static ArenaPicker.Candidate arena(String id, String group,
                                               boolean joinable) {
        return new ArenaPicker.Candidate(id, group, joinable);
    }

    /** The shipped profile shape: 2 Solo, 1 Duplas, 1 Trios. */
    private static List<ArenaPicker.Candidate> profile(
            boolean snowJoinable, boolean speedwayJoinable) {
        return List.of(
                arena("snow_islands", "Doubles", true),
                arena("snow_islands_solo", "Solo", snowJoinable),
                arena("snow_islands_trios", "Trios", true),
                arena("speedway", "Solo", speedwayJoinable));
    }

    @Test
    void soloDrawSplitsBetweenBothMaps() {
        Random random = new Random(42);
        Map<String, Integer> counts = new HashMap<>();
        int draws = 4000;
        for (int i = 0; i < draws; i++) {
            var picked = ArenaPicker.pick(profile(true, true),
                    "solo", random);
            assertTrue(picked.isPresent());
            counts.merge(picked.get().arenaId(), 1, Integer::sum);
        }
        // Only the two Solo maps, each with a real share (uniform
        // draw, seeded so this never flakes).
        assertEquals(2, counts.size(), counts.toString());
        for (String id : List.of("snow_islands_solo", "speedway")) {
            int count = counts.getOrDefault(id, 0);
            assertTrue(count > draws * 0.35 && count < draws * 0.65,
                    id + " got " + count + "/" + draws);
        }
    }

    @Test
    void fullOrBusySoloMapFallsBackToTheOther() {
        Random random = new Random(7);
        for (int i = 0; i < 200; i++) {
            assertEquals("speedway", ArenaPicker.pick(
                    profile(false, true), "solo", random)
                    .orElseThrow().arenaId());
            assertEquals("snow_islands_solo", ArenaPicker.pick(
                    profile(true, false), "solo", random)
                    .orElseThrow().arenaId());
        }
    }

    @Test
    void noSoloMapAvailableMeansNoDraw() {
        Random random = new Random(7);
        assertTrue(ArenaPicker.pick(profile(false, false),
                "solo", random).isEmpty());
        assertTrue(ArenaPicker.pick(List.of(), "solo", random)
                .isEmpty());
        // A group with no maps at all is empty too, never a
        // wrong-group arena.
        assertTrue(ArenaPicker.pick(profile(true, true),
                "quartetos", random).isEmpty());
    }

    @Test
    void duplasAndTriosStayInTheirGroup() {
        Random random = new Random(99);
        for (int i = 0; i < 200; i++) {
            assertEquals("snow_islands", ArenaPicker.pick(
                    profile(true, true), "duplas", random)
                    .orElseThrow().arenaId());
            assertEquals("snow_islands_trios", ArenaPicker.pick(
                    profile(true, true), "Trios", random)
                    .orElseThrow().arenaId());
        }
        // Solo map busy does not push a Duplas player into Solo.
        assertEquals("snow_islands", ArenaPicker.pick(
                profile(false, false), "doubles", random)
                .orElseThrow().arenaId());
    }

    @Test
    void ungroupedDrawOnlyPicksJoinableArenas() {
        Random random = new Random(123);
        List<ArenaPicker.Candidate> candidates = List.of(
                arena("snow_islands_solo", "Solo", false),
                arena("speedway", "Solo", false),
                arena("snow_islands", "Doubles", true));
        for (int i = 0; i < 100; i++)
            assertEquals("snow_islands", ArenaPicker.pick(
                    candidates, null, random).orElseThrow().arenaId());
        assertTrue(ArenaPicker.pick(
                List.of(arena("speedway", "Solo", false)),
                null, random).isEmpty());
    }
}
