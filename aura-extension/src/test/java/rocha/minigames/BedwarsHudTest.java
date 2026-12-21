package rocha.minigames;

import org.bukkit.Location;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import rocha.aura.api.AuraSystemsApi;
import rocha.aura.api.extension.ExtensionCommand;
import rocha.aura.api.extension.ExtensionContext;
import rocha.aura.api.extension.ExtensionModule;
import rocha.aura.api.hud.HudService;
import rocha.aura.api.hud.HudState;
import rocha.aura.api.hud.HudToast;
import rocha.aura.api.session.ContextSessionApi;

import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * HUD snapshot/toast and frozen-baseline stats, without a server:
 * snapshot keys by colorName (speedway ids are PT), toast text
 * per player language from the existing PT/EN lang, and the host
 * baseline frozen on first activation (never a growing total).
 * Rendering/fallback on a real client stays a server retest.
 */
class BedwarsHudTest {

    // ---- snapshot ----

    @Test
    void snapshotKeysByColorNameWithAllEightColors() {
        UUID blue1 = UUID.randomUUID();
        UUID red1 = UUID.randomUUID();
        UUID red2 = UUID.randomUUID();
        var snapshot = BedwarsHud.snapshot(List.of(
                // speedway: id azul/vermelho, Color BLUE/RED; the
                // view only carries colorName, never the id.
                new BedwarsHud.TeamView("BLUE", true, true,
                        List.of(blue1)),
                new BedwarsHud.TeamView("RED", true, false,
                        List.of(red1, red2)),
                new BedwarsHud.TeamView("GREEN", false, true,
                        List.of())),
                true);
        var values = snapshot.values();
        assertEquals("true", values.get("bw_team_blue_active"));
        assertEquals("§9Azul", values.get("bw_team_blue_name"));
        assertEquals("alive", values.get("bw_team_blue_bed"));
        assertEquals("true", values.get("bw_team_blue_1_active"));
        assertEquals("false", values.get("bw_team_blue_2_active"));
        assertEquals(blue1, snapshot.heads().get("bw_team_blue_1"));
        assertEquals("broken", values.get("bw_team_red_bed"));
        assertEquals("§cVermelho", values.get("bw_team_red_name"));
        assertEquals(red1, snapshot.heads().get("bw_team_red_1"));
        assertEquals(red2, snapshot.heads().get("bw_team_red_2"));
        assertEquals("false", values.get("bw_team_red_3_active"));
        assertNull(snapshot.heads().get("bw_team_red_3"));
        // Every arena team shows, even an empty one: row active
        // with its bed icon. Only a color the arena does not
        // have is inactive/absent, name still declared.
        assertEquals("true", values.get("bw_team_green_active"));
        assertEquals("alive", values.get("bw_team_green_bed"));
        assertEquals("false",
                values.get("bw_team_green_1_active"));
        assertEquals("false", values.get("bw_team_pink_active"));
        assertEquals("absent", values.get("bw_team_pink_bed"));
        assertEquals("§dRosa", values.get("bw_team_pink_name"));
        for (String color : BedwarsHud.COLORS) {
            assertTrue(values.containsKey(
                    "bw_team_" + color + "_active"), color);
            assertTrue(values.containsKey(
                    "bw_team_" + color + "_bed"), color);
        }
        var english = BedwarsHud.snapshot(List.of(), false);
        assertEquals("§cRed",
                english.values().get("bw_team_red_name"));
        assertEquals("§bAqua",
                english.values().get("bw_team_aqua_name"));
    }

    @Test
    void snapshotCapsHeadsAtThreeInStableOrder() {
        List<UUID> alive = List.of(UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID());
        var snapshot = BedwarsHud.snapshot(List.of(
                new BedwarsHud.TeamView("YELLOW", true, false,
                        alive),
                // Everyone eliminated and gone: row stays with
                // the broken-bed icon, no heads.
                new BedwarsHud.TeamView("GRAY", false, false,
                        List.of())),
                true);
        assertEquals(alive.get(0),
                snapshot.heads().get("bw_team_yellow_1"));
        assertEquals(alive.get(2),
                snapshot.heads().get("bw_team_yellow_3"));
        assertEquals(3, snapshot.heads().size());
        assertEquals("true",
                snapshot.values().get("bw_team_gray_active"));
        assertEquals("broken",
                snapshot.values().get("bw_team_gray_bed"));
        assertEquals("false",
                snapshot.values().get("bw_team_gray_1_active"));
    }

    @Test
    void colorKeyNormalizesArenaColorNames() {
        assertEquals("red", BedwarsHud.colorKey("DARK_RED"));
        assertEquals("blue", BedwarsHud.colorKey(" blue "));
        assertEquals("aqua", BedwarsHud.colorKey("CYAN"));
        assertEquals("pink", BedwarsHud.colorKey("MAGENTA"));
        assertEquals("gray", BedwarsHud.colorKey("DARK_GRAY"));
        assertNull(BedwarsHud.colorKey("GOLD"));
        assertNull(BedwarsHud.colorKey(null));
    }

    // ---- toast / show / hide / clear ----

    @Test
    void toastTextFollowsPlayerLanguage() {
        FakeContext context = new FakeContext(null);
        BedwarsHud hud = new BedwarsHud(context,
                new MinigamesLang(context));
        Player pt = player("Ana", "pt-BR");
        Player en = player("Bob", "en-US");
        hud.toastAll(List.of(pt, en), "bed", 80,
                BedwarsHud.PRIORITY_CRITICAL, (viewer, portuguese) ->
                        new String[] {hud.teamName("RED", portuguese),
                                hud.text(portuguese,
                                        "bedwars.bed-broken",
                                        "team", hud.teamName("RED",
                                                portuguese),
                                        "player", "Steve"),
                                ""});
        assertEquals(2, context.hud.toasts.size());
        HudToast ptToast = context.hud.toasts.get(0);
        assertEquals("bed", ptToast.icon());
        assertEquals("Vermelho", ptToast.title());
        assertTrue(ptToast.line1().contains("foi quebrada"),
                ptToast.line1());
        assertEquals(80, ptToast.durationTicks());
        HudToast enToast = context.hud.toasts.get(1);
        assertEquals("Red", enToast.title());
        assertTrue(enToast.line1().contains("was broken"),
                enToast.line1());
        for (HudToast toast : context.hud.toasts) {
            assertFalse(toast.line1().contains("&"), toast.line1());
            assertFalse(toast.line1().contains("§"), toast.line1());
        }
    }

    @Test
    void showGatedByAvailableToastIsNot() {
        FakeContext context = new FakeContext(null);
        BedwarsHud hud = new BedwarsHud(context,
                new MinigamesLang(context));
        Player player = player("Ana", "pt-BR");
        var teams = List.of(new BedwarsHud.TeamView("RED", true,
                true, List.of(player.getUniqueId())));
        assertFalse(hud.show(player, teams),
                "no renderer: sidebar fallback only");
        assertTrue(context.hud.shows.isEmpty());
        // Toast still goes out: the host decides the fallback
        // (actionbar), we never duplicate it ourselves.
        hud.toastAll(List.of(player), "kill", 50,
                BedwarsHud.PRIORITY_NORMAL,
                (viewer, pt) -> new String[] {"Ana", "", ""});
        assertEquals(1, context.hud.toasts.size());
        context.hud.available.add(player.getUniqueId());
        assertTrue(hud.show(player, teams),
                "drawn HUD: caller drops the game sidebar");
        assertEquals(1, context.hud.shows.size());
        HudState state = context.hud.shows.get(0);
        assertEquals("bedwars", state.hudId());
        assertEquals("true",
                state.values().get("bw_team_red_active"));
        assertEquals(player.getUniqueId(),
                state.heads().get("bw_team_red_1"));
        // Leave cycle: hide only the BedWars HUD, never a global
        // clear that would erase another system's HUD/toasts.
        hud.hide(player);
        assertEquals(List.of("bedwars"), context.hud.hides);
        assertEquals(0, context.hud.clears);
        // Re-enter shows again; leaving again hides again.
        assertTrue(hud.show(player, teams));
        hud.hide(player);
        assertEquals(List.of("bedwars", "bedwars"),
                context.hud.hides);
        assertEquals(0, context.hud.clears);
    }

    // ---- frozen baseline stats ----

    @Test
    void baselineFreezesOnceAndNeverRepublishesGrowingTotal(
            @TempDir Path folder) throws Exception {
        UUID ana = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        writeStats(folder, """
                migration:
                  legacy-db-imported: true
                players:
                  %s:
                    kills: 10
                    deaths: 4
                  %s:
                    kills: 0
                    deaths: 0
                """.formatted(ana, bob));
        FakeContext context = new FakeContext(folder.toFile());
        PlayerDataStore data = store(context);
        assertEquals(2, data.publishFrozenBaseline());
        assertTrue(context.sessions.reports.contains(
                ana + ":10:4"), context.sessions.reports.toString());
        assertTrue(context.sessions.reports.contains(bob + ":0:0"));
        // New events grow stats.yml but publish nothing: the host
        // measures them by context itself.
        data.recordKill(ana, 0);
        data.recordDeath(ana);
        data.recordFinalKill(ana, 0);
        assertEquals(12, data.stats(ana).kills());
        assertEquals(2, context.sessions.reports.size());
        // Next boot republishes the same frozen map, unchanged.
        FakeContext reboot = new FakeContext(folder.toFile());
        PlayerDataStore reloaded = store(reboot);
        assertEquals(2, reloaded.publishFrozenBaseline());
        assertTrue(reboot.sessions.reports.contains(ana + ":10:4"),
                reboot.sessions.reports.toString());
        // A player created after the freeze has implicit zero
        // baseline: nothing of theirs is published.
        UUID caio = UUID.randomUUID();
        reloaded.recordKill(caio, 0);
        reboot.sessions.reports.clear();
        assertEquals(2, reloaded.publishFrozenBaseline());
        assertTrue(reboot.sessions.reports.stream()
                .noneMatch(report -> report.startsWith(
                        caio.toString())));
    }

    @Test
    void lateLegacyImportRaisesFrozenBaselineIdempotently(
            @TempDir Path folder) throws Exception {
        UUID ana = UUID.randomUUID();
        writeStats(folder, """
                migration:
                  legacy-db-imported: true
                players:
                  %s:
                    kills: 10
                    deaths: 4
                """.formatted(ana));
        FakeContext context = new FakeContext(folder.toFile());
        PlayerDataStore data = store(context);
        // Before the freeze the import raise is a no-op: the
        // freeze itself captures the imported totals.
        data.raiseBaselineFromLegacy(ana, 99, 99);
        data.publishFrozenBaseline();
        assertEquals(List.of(ana + ":10:4"),
                context.sessions.reports);
        // Post-freeze play, then the legacy DB finally imports:
        // only the frozen history rises, to the legacy totals.
        data.recordKill(ana, 0);
        data.raiseBaselineFromLegacy(ana, 25, 9);
        data.raiseBaselineFromLegacy(ana, 25, 9);
        data.raiseBaselineFromLegacy(ana, 3, 1);
        context.sessions.reports.clear();
        data.publishFrozenBaseline();
        assertEquals(List.of(ana + ":25:9"),
                context.sessions.reports);
    }

    // ---- fakes ----

    private PlayerDataStore store(FakeContext context) {
        PlayerDataStore data = new PlayerDataStore(context,
                new MinigamesConfig(context));
        data.load();
        return data;
    }

    private void writeStats(Path folder, String yaml)
            throws Exception {
        Files.writeString(folder.resolve("stats.yml"), yaml);
    }

    private Player player(String name, String languageTag) {
        UUID id = UUID.randomUUID();
        Locale locale = Locale.forLanguageTag(languageTag);
        return (Player) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> id;
                    case "getName" -> name;
                    case "locale" -> locale;
                    case "isOnline" -> true;
                    case "hashCode" -> id.hashCode();
                    case "equals" -> proxy == args[0];
                    case "toString" -> name;
                    default -> method.getReturnType() == boolean.class
                            ? false
                            : method.getReturnType().isPrimitive()
                                    ? 0 : null;
                });
    }

    static final class FakeHud implements HudService {
        final Set<UUID> available = new HashSet<>();
        final List<HudState> shows = new ArrayList<>();
        final List<HudToast> toasts = new ArrayList<>();
        final List<String> hides = new ArrayList<>();
        int clears;

        @Override public boolean available(Player player) {
            return available.contains(player.getUniqueId());
        }
        @Override public boolean toast(Player player,
                                       HudToast toast) {
            toasts.add(toast);
            return true;
        }
        @Override public boolean show(Player player,
                                      HudState state) {
            shows.add(state);
            return true;
        }
        @Override public void registerRenderer(Renderer renderer) {}
        @Override public void unregisterRenderer(
                Renderer renderer) {}
        @Override public void hide(Player player, String hudId) {
            hides.add(hudId);
        }
        @Override public void clear(Player player) { clears++; }
    }

    static final class FakeSessions implements ContextSessionApi {
        final List<String> reports = new ArrayList<>();

        @Override public void reportMinigameStats(UUID playerId,
                                                  int kills,
                                                  int deaths) {
            reports.add(playerId + ":" + kills + ":" + deaths);
        }
        @Override public EnterResult enterContext(Player player,
                String profileId, String modeId) {
            return EnterResult.FAILED;
        }
        @Override public EnterResult enterContext(Player player,
                String profileId, String modeId, Location at) {
            return EnterResult.FAILED;
        }
        @Override public ExitResult exitContext(Player player) {
            return ExitResult.FAILED;
        }
        @Override public Optional<SessionInfo> currentSession(
                UUID playerId) {
            return Optional.empty();
        }
        @Override public boolean changeMode(Player player,
                                            String modeId) {
            return false;
        }
        @Override public boolean showVisualLevel(Player player,
                float progress, int level) {
            return false;
        }
        @Override public void clearVisualLevel(Player player) {}
        @Override public RewardResult rewardMoney(UUID playerId,
                long cents, String reason, String key) {
            return RewardResult.FAILED;
        }
    }

    static final class FakeContext implements ExtensionContext {
        final FakeHud hud = new FakeHud();
        final FakeSessions sessions = new FakeSessions();
        private final File dataFolder;
        private final Logger logger =
                Logger.getLogger("bedwars-hud-test");

        FakeContext(File dataFolder) {
            this.dataFolder = dataFolder;
        }

        @Override public HudService hud() { return hud; }
        @Override public ContextSessionApi sessions() {
            return sessions;
        }
        @Override public File dataFolder() { return dataFolder; }
        @Override public String activeLanguage() { return "pt-BR"; }
        @Override public Logger logger() { return logger; }
        @Override public JavaPlugin plugin() { return null; }
        @Override public String extensionId() {
            return "rocha-minigames";
        }
        @Override public String extensionName() { return "test"; }
        @Override public String extensionVersion() {
            return "2.3.0";
        }
        @Override public String authorId() { return "rocha"; }
        @Override public String authorName() { return "Rocha"; }
        @Override public String defaultLanguage() {
            return "pt-BR";
        }
        @Override public File sourceJar() { return null; }
        @Override public FileConfiguration config() { return null; }
        @Override public void saveConfig() {}
        @Override public void reloadConfig() {}
        @Override public void registerCommand(
                ExtensionCommand command) {}
        @Override public void registerModule(
                ExtensionModule module) {}
        @Override public AuraSystemsApi systems() { return null; }
        @Override public boolean openMenu(Player player,
                                          String menuId) {
            return false;
        }
        @Override public boolean isBedrockPlayer(Player player) {
            return false;
        }
    }
}
