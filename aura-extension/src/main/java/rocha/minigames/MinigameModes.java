package rocha.minigames;

import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Mode registry: the shell every mode plugs into. A mode only
 * declares identity and asks the service to enter/leave; the host
 * (Lite) owns session/snapshot/XP and tab/nametag/scoreboard through
 * sessions()/presence(), so a new mode (BedWars classic, duel, other
 * FFA) is a new handler here, never a parallel profile/tab path.
 *
 * <p>This milestone ships lobby2 + MacePvP playable. BedWars classic
 * and duel are registered as known-but-not-yet modes so menus and
 * commands answer honestly ("next milestone") instead of pretending,
 * and their handlers land here in the next milestone reusing the
 * current engine inside the extension.
 */
public final class MinigameModes {
    public interface ModeHandler {
        String id();
        String labelPt();
        String labelEn();
        Material icon();
        boolean playable();
        /** Enter this mode; service owns session/presence wiring. */
        void enter(Player player);
    }

    private final Map<String, ModeHandler> modes = new LinkedHashMap<>();
    private final Map<String, String> aliases = new LinkedHashMap<>();

    public void register(ModeHandler handler, String... names) {
        modes.put(handler.id(), handler);
        aliases.put(handler.id(), handler.id());
        for (String name : names)
            aliases.put(normalize(name), handler.id());
    }

    public ModeHandler byId(String raw) {
        String id = aliases.get(normalize(raw));
        return id == null ? null : modes.get(id);
    }

    public List<ModeHandler> all() {
        return List.copyOf(modes.values());
    }

    static String normalize(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT)
                .replace("-", "").replace("_", "").replace(" ", "");
    }

    /** A registered mode whose engine arrives in a later milestone. */
    public record PendingMode(String id, String labelPt, String labelEn,
                              Material icon, MinigameService service)
            implements ModeHandler {
        @Override public boolean playable() { return false; }
        @Override public void enter(Player player) {
            service.comingSoon(player, this);
        }
    }
}
