package rocha.minigames;

import org.bukkit.entity.Player;
import rocha.aura.api.extension.ExtensionContext;
import rocha.aura.api.hud.HudService;
import rocha.aura.api.hud.HudState;
import rocha.aura.api.hud.HudToast;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;

/**
 * BedWars HUD declared to the Lite host (context.hud()): the
 * extension only sends state/toasts, the host renders (or falls
 * back, e.g. actionbar without a renderer). The sidebar stays as
 * the Bedrock/no-HUD fallback, so nothing here is load-bearing:
 * every host call is guarded and a missing/older HUD contract
 * never breaks the match. While this HUD is drawn the host
 * suppresses the game sidebar (one board only); without a
 * renderer, or on Bedrock, the sidebar comes back on its own.
 *
 * <p>Snapshot keys are by team color (colorName), never by arena
 * team id: speedway teams are azul/vermelho/... with Color BLUE/
 * RED. All eight colors are always declared so the layout is
 * stable. Every team the arena has is active, occupied or not,
 * eliminated or not: a team with no bed shows the broken-bed
 * icon it already had, never disappears. Only a color the arena
 * does not have is active=false with bed=absent. Slots 1..3 are
 * the living members in stable join order, heads carry UUIDs.
 */
final class BedwarsHud {
    static final String HUD_ID = "bedwars";

    /** Fixed layout order of the bedwars HUD. */
    static final List<String> COLORS = List.of("red", "blue",
            "green", "yellow", "aqua", "pink", "white", "gray");

    // Section-sign codes, the format the HUD layout itself uses
    // (pattern "§cVermelho" in the original config). The renderer
    // only parses §: an "&c" here would draw literally, widening
    // the name until the first face covers its last letters.
    private static final Map<String, String> COLOR_CODES = Map.of(
            "red", "§c", "blue", "§9", "green", "§a", "yellow", "§e",
            "aqua", "§b", "pink", "§d", "white", "§f", "gray", "§7");

    // Toast priorities: higher wins the slot when toasts collide.
    static final int PRIORITY_NORMAL = 1;
    static final int PRIORITY_IMPORTANT = 2;
    static final int PRIORITY_CRITICAL = 3;

    /**
     * One arena team as the snapshot sees it: raw colorName from
     * the arena config, whether anyone is on the team, bed state
     * and the living members (alive, not spectator) in stable
     * join order.
     */
    record TeamView(String colorName, boolean occupied,
                    boolean bedAlive, List<UUID> aliveMembers) {}

    record Snapshot(Map<String, String> values,
                    Map<String, UUID> heads) {}

    private final ExtensionContext context;
    private final MinigamesLang lang;
    private boolean failureLogged;

    BedwarsHud(ExtensionContext context, MinigamesLang lang) {
        this.context = context;
        this.lang = lang;
    }

    // ---- snapshot (pure, tested directly) ----

    /** Arena colorName -> HUD color key, or null outside the 8. */
    static String colorKey(String colorName) {
        if (colorName == null) return null;
        return switch (colorName.trim().toUpperCase(Locale.ROOT)) {
            case "RED", "DARK_RED" -> "red";
            case "BLUE", "DARK_BLUE" -> "blue";
            case "GREEN", "DARK_GREEN" -> "green";
            case "YELLOW" -> "yellow";
            case "AQUA", "DARK_AQUA", "CYAN" -> "aqua";
            case "PINK", "MAGENTA", "LIGHT_PURPLE" -> "pink";
            case "WHITE" -> "white";
            case "GRAY", "DARK_GRAY", "BLACK" -> "gray";
            default -> null;
        };
    }

    /** Colored team name for the viewer's language: "§cVermelho". */
    static String coloredName(String color, boolean portuguese) {
        return COLOR_CODES.getOrDefault(color, "§f")
                + ArenaDef.teamName(color, portuguese);
    }

    static Snapshot snapshot(List<TeamView> teams,
                             boolean portuguese) {
        Map<String, TeamView> byColor = new LinkedHashMap<>();
        if (teams != null)
            for (TeamView team : teams) {
                String color = colorKey(team.colorName());
                if (color == null) continue;
                TeamView current = byColor.get(color);
                // Duplicate color in one arena should not happen;
                // an occupied team wins over an empty namesake.
                if (current == null
                        || (!current.occupied() && team.occupied()))
                    byColor.put(color, team);
            }
        Map<String, String> values = new LinkedHashMap<>();
        Map<String, UUID> heads = new LinkedHashMap<>();
        for (String color : COLORS) {
            TeamView team = byColor.get(color);
            // Every arena team shows, even empty/eliminated: the
            // row and its bed icon (broken when the bed is gone)
            // stay; only a color outside the arena is absent.
            boolean active = team != null;
            String base = "bw_team_" + color;
            values.put(base + "_active", Boolean.toString(active));
            values.put(base + "_name",
                    coloredName(color, portuguese));
            values.put(base + "_bed", !active ? "absent"
                    : team.bedAlive() ? "alive" : "broken");
            List<UUID> alive = active && team.occupied()
                    && team.aliveMembers() != null
                    ? team.aliveMembers() : List.of();
            for (int slot = 1; slot <= 3; slot++) {
                boolean filled = slot <= alive.size()
                        && alive.get(slot - 1) != null;
                values.put(base + "_" + slot + "_active",
                        Boolean.toString(filled));
                if (filled)
                    heads.put(base + "_" + slot,
                            alive.get(slot - 1));
            }
        }
        return new Snapshot(values, heads);
    }

    // ---- host calls (guarded; sidebar remains the fallback) ----

    private HudService hud() {
        try {
            return context.hud();
        } catch (Throwable failure) {
            logFailure(failure);
            return null;
        }
    }

    private void logFailure(Throwable failure) {
        if (failureLogged) return;
        failureLogged = true;
        context.logger().warning("HUD do host indisponivel ("
                + failure + "); BedWars segue com sidebar/chat.");
    }

    /**
     * 1x/s from refreshVisuals for every member/spectator.
     * True only when a renderer actually drew the HUD: the
     * caller then drops the game sidebar (the host suppresses
     * it too), and false keeps the sidebar as the fallback.
     */
    boolean show(Player player, List<TeamView> teams) {
        HudService hud = hud();
        if (hud == null || player == null) return false;
        try {
            if (!hud.available(player)) return false;
            Snapshot snapshot = snapshot(teams, portuguese(player));
            return hud.show(player, new HudState(HUD_ID,
                    snapshot.values(), snapshot.heads()));
        } catch (Throwable failure) {
            logFailure(failure);
            return false;
        }
    }

    void hide(Player player) {
        HudService hud = hud();
        if (hud == null || player == null) return;
        try {
            hud.hide(player, HUD_ID);
        } catch (Throwable failure) {
            logFailure(failure);
        }
    }

    void clear(Player player) {
        HudService hud = hud();
        if (hud == null || player == null) return;
        try {
            hud.clear(player);
        } catch (Throwable failure) {
            logFailure(failure);
        }
    }

    /**
     * Toast to the current audience. Never gated on available():
     * without a renderer the host decides the fallback (actionbar),
     * so Bedrock never gets the same information twice from us.
     * Text is built per recipient language: {title, line1, line2}.
     */
    void toastAll(Collection<Player> audience, String icon,
                  int durationTicks, int priority,
                  BiFunction<Player, Boolean, String[]> text) {
        HudService hud = hud();
        if (hud == null || audience == null) return;
        for (Player player : audience) {
            if (player == null) continue;
            try {
                String[] lines = text.apply(player,
                        portuguese(player));
                hud.toast(player, new HudToast(icon,
                        line(lines, 0), line(lines, 1),
                        line(lines, 2), durationTicks, priority));
            } catch (Throwable failure) {
                logFailure(failure);
            }
        }
    }

    private static String line(String[] lines, int index) {
        return lines == null || index >= lines.length
                || lines[index] == null ? "" : lines[index];
    }

    // ---- language ----

    /**
     * Player language from the client locale; anything but PT/EN
     * falls back to the server language the chat already uses.
     */
    boolean portuguese(Player player) {
        if (player != null) {
            Locale locale = player.locale();
            if (locale != null) {
                String language = locale.getLanguage();
                if ("pt".equals(language)) return true;
                if ("en".equals(language)) return false;
            }
        }
        return lang.portuguese();
    }

    /** Existing PT/EN lang text, plain (no color codes) for HUD. */
    String text(boolean portuguese, String key,
                String... replacements) {
        return MinigamesLang.plain(lang.raw(
                portuguese ? "pt-BR" : "en-US", key, replacements));
    }

    /** Plain team name by arena colorName, viewer language. */
    String teamName(String colorName, boolean portuguese) {
        String color = colorKey(colorName);
        return ArenaDef.teamName(
                color == null ? colorName : color, portuguese);
    }
}
