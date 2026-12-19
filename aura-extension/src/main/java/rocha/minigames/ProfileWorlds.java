package rocha.minigames;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import rocha.aura.api.extension.ExtensionContext;
import rocha.aura.api.extension.ManagedAsset;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Profile world provisioning, restored from the old process
 * (master ProfileBootstrap): ONE zip with every profile world from
 * the GitLab manifest asset {@code bedwars_profile_worlds} (same
 * URL/SHA the host manifest publishes; embedded fallback below is
 * the same row), downloaded by the extension itself on first boot,
 * SHA-256 verified, HTTPS only, size cap + timeouts, zip-slip
 * rejected, extracted only for worlds that are missing, into the
 * Paper dimension layout ({@code <level>/dimensions/minecraft/
 * <world>}) or the legacy root folder, with the old
 * {@code .bw-profile-world-v1} marker. No platform/arena is ever
 * fabricated: a world that could not be provisioned stays
 * unavailable and entry is refused with a PT/EN message.
 *
 * <p>Preservation (where this deliberately differs from the old
 * bootstrap, which deleted any folder without the marker): an
 * existing world with regions is the owner's and is preserved
 * as-is, marker or not. The only folders replaced are the empty
 * invented lobby2/minigames platforms from Marco 2/3, and only
 * with proof (Marco config signature + exact platform blocks +
 * no player data + no construction outside the platform), after
 * a full backup, with a written report. Any doubt preserves.
 * Download/hash failure changes nothing on disk: extraction goes
 * to staging first and only a verified pack is moved into place.
 */
final class ProfileWorlds {
    static final List<String> PROFILE_WORLDS = List.of(
            "lobby2", "minigames", "snow_islands",
            "snow_islands_solo", "snow_islands_trios", "speedway");
    static final String MARKER = ".bw-profile-world-v1";
    static final String ASSET_KEY = "bedwars_profile_worlds";
    private static final long MAX_PACK_BYTES = 512L * 1024 * 1024;
    // Same row the Lite embedded manifest publishes (offline
    // fallback when the host manifest is unreachable).
    private static final String FALLBACK_URL =
            "https://gitlab.com/rochaproject/archive/-/raw/main/"
            + "auraessentials/bedwars-profile-worlds.zip"
            + "?ref_type=heads&inline=false";
    private static final String FALLBACK_SHA256 =
            "e2ee664a99f3fc44f33aa6d0d246b0a981f71b75ad2607ca63f2bbb4520a1361";

    record Result(Set<String> ready, Set<String> unavailable,
                  List<String> notes) {}

    private final ExtensionContext context;
    private final MinigamesConfig config;
    private final Path worldContainer;
    private final Path levelDir; // null on legacy layout
    private final List<String> notes = new ArrayList<>();

    ProfileWorlds(ExtensionContext context, MinigamesConfig config) {
        this.context = context;
        this.config = config;
        this.worldContainer = Bukkit.getWorldContainer().toPath();
        this.levelDir = levelDirectory();
    }

    private static Path levelDirectory() {
        try {
            Object raw = Bukkit.getServer().getClass()
                    .getMethod("getLevelDirectory")
                    .invoke(Bukkit.getServer());
            return raw instanceof Path path ? path : null;
        } catch (Throwable ignored) {
            return null; // legacy layout
        }
    }

    boolean dimensionStorage() { return levelDir != null; }

    /** Destination folder for a world in the active layout. */
    Path folder(String worldName) {
        return folder(worldContainer, levelDir, worldName);
    }

    static Path folder(Path container, Path levelDir, String name) {
        if (levelDir != null)
            return levelDir.resolve("dimensions").resolve("minecraft")
                    .resolve(name);
        return container.resolve(name);
    }

    /** Existing folder (modern first, then legacy), or destination. */
    Path existingFolder(String worldName) {
        Path modern = folder(worldName);
        if (hasRegionFiles(modern)) return modern;
        Path legacy = worldContainer.resolve(worldName);
        if (hasRegionFiles(legacy)
                || Files.isRegularFile(legacy.resolve("level.dat")))
            return legacy;
        return modern;
    }

    boolean hasWorld(String worldName) {
        return Bukkit.getWorld(worldName) != null
                || hasRegionFiles(existingFolder(worldName));
    }

    static boolean hasRegionFiles(Path folder) {
        Path region = folder.resolve("region");
        if (!Files.isDirectory(region)) return false;
        try (var stream = Files.list(region)) {
            return stream.anyMatch(path -> path.getFileName()
                    .toString().endsWith(".mca"));
        } catch (IOException e) {
            return false;
        }
    }

    private boolean hasMarker(Path folder) {
        return Files.isRegularFile(folder.resolve(MARKER));
    }

    // ---- provisioning ----

    Result provision() {
        Set<String> ready = new LinkedHashSet<>();
        Set<String> wanted = new LinkedHashSet<>();
        Set<String> replaceInvented = new LinkedHashSet<>();
        for (String name : PROFILE_WORLDS) {
            if (Bukkit.getWorld(name) != null) {
                // Loaded world is never touched; an invented one
                // loaded at boot is replaced on the next boot.
                ready.add(name);
                notes.add(name + ": ja carregado, preservado "
                        + "(loaded, preserved).");
                continue;
            }
            Path folder = existingFolder(name);
            if (hasRegionFiles(folder) && hasMarker(folder)) {
                ready.add(name);
                continue;
            }
            if (hasRegionFiles(folder)) {
                if (isInventedPlatform(name, folder)) {
                    wanted.add(name);
                    replaceInvented.add(name);
                    notes.add(name + ": plataforma inventada dos "
                            + "Marcos 2/3 detectada com prova; sera "
                            + "substituida com backup (invented "
                            + "platform, replaced with backup).");
                } else {
                    // Owner/old world without marker: preserve,
                    // unlike the old bootstrap which deleted it.
                    ready.add(name);
                    notes.add(name + ": mundo existente sem marker "
                            + "preservado como esta (existing world "
                            + "preserved).");
                }
                continue;
            }
            wanted.add(name);
        }
        if (!wanted.isEmpty()) {
            try {
                downloadAndInstall(wanted, replaceInvented);
            } catch (Exception ex) {
                // Network/hash failure: boot continues, nothing on
                // disk was deleted, modes stay unavailable PT/EN.
                notes.add("Pacote de mundos nao provisionado / world "
                        + "pack not provisioned: " + ex.getMessage());
                context.logger().warning("[mundos] Nao foi possivel "
                        + "provisionar os mundos do perfil " + wanted
                        + " / could not provision profile worlds: "
                        + ex.getMessage());
            }
            for (String name : wanted)
                if (hasRegionFiles(existingFolder(name))
                        && (hasMarker(existingFolder(name))
                                || !replaceInvented.contains(name)))
                    ready.add(name);
        }
        ensureFfaBackup(ready);
        writeReport(ready, wanted);
        Set<String> unavailable = new LinkedHashSet<>(PROFILE_WORLDS);
        unavailable.removeAll(ready);
        for (String note : notes)
            context.logger().info("[mundos] " + note);
        return new Result(Set.copyOf(ready), Set.copyOf(unavailable),
                List.copyOf(notes));
    }

    private ManagedAsset asset() {
        ManagedAsset fromHost = null;
        try {
            fromHost = context.managedAsset(ASSET_KEY);
        } catch (Throwable ignored) { /* older host */ }
        if (fromHost != null && fromHost.usable()) return fromHost;
        return new ManagedAsset(ASSET_KEY, "1.0.0", FALLBACK_URL,
                FALLBACK_SHA256);
    }

    private void downloadAndInstall(Set<String> wanted,
                                    Set<String> replaceInvented)
            throws Exception {
        ManagedAsset asset = asset();
        if (!asset.usable())
            throw new IOException("asset " + ASSET_KEY
                    + " sem URL HTTPS/SHA-256 no manifesto");
        Path cache = context.dataFolder().toPath().resolve("cache");
        Files.createDirectories(cache);
        Path pack = cache.resolve("bedwars-profile-worlds.zip");
        Path staging = cache.resolve("world-staging");
        try {
            download(asset.url(), pack);
            String actual = sha256(pack);
            if (!actual.equalsIgnoreCase(asset.sha256()))
                throw new IOException("SHA-256 do pacote de mundos "
                        + "diverge do manifesto / world pack hash "
                        + "mismatch");
            deleteTree(staging);
            Set<String> extracted = extractPack(pack, staging, wanted);
            for (String name : wanted) {
                Path staged = staging.resolve(name);
                if (!extracted.contains(name)
                        || !hasRegionFiles(staged))
                    throw new IOException("mundo " + name
                            + " ausente no pacote / missing in pack");
            }
            // Verified pack staged: only now touch world folders.
            for (String name : wanted) {
                Path destination = folder(name);
                Path existing = existingFolder(name);
                Path backup = null;
                if (Files.exists(existing)
                        && (replaceInvented.contains(name)
                                || hasRegionFiles(existing))) {
                    backup = backupFolder(name, existing);
                    deleteTree(existing);
                }
                Files.createDirectories(destination.getParent());
                try {
                    Files.move(staging.resolve(name), destination);
                } catch (IOException moveFailure) {
                    if (backup != null && !Files.exists(existing))
                        Files.move(backup, existing);
                    throw moveFailure;
                }
                Files.writeString(destination.resolve(MARKER),
                        "bedwars-profile-worlds-v1\n",
                        StandardCharsets.UTF_8);
                notes.add(name + ": provisionado do pacote "
                        + "(provisioned from the world pack)"
                        + (backup == null ? "."
                                : "; backup em " + backup + "."));
            }
        } finally {
            try { Files.deleteIfExists(pack); }
            catch (IOException ignored) { }
            try { deleteTree(staging); }
            catch (IOException ignored) { }
        }
    }

    private Path backupFolder(String name, Path existing)
            throws IOException {
        String stamp = LocalDateTime.now().format(
                DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Path backupRoot = context.dataFolder().toPath()
                .resolve("backups").resolve("invented-before-profile");
        Files.createDirectories(backupRoot);
        Path backup = backupRoot.resolve(name + "-" + stamp);
        copyTree(existing, backup);
        return backup;
    }

    /** Old FFA reset backup: Cache/minigames.zip, created once. */
    private void ensureFfaBackup(Set<String> ready) {
        if (!ready.contains(config.arenaWorld())) return;
        Path cache = context.dataFolder().toPath().resolve("Cache");
        Path backup = cache.resolve(config.arenaWorld() + ".zip");
        if (Files.isRegularFile(backup)) return;
        Path folder = existingFolder(config.arenaWorld());
        if (!hasRegionFiles(folder)) return;
        try {
            Files.createDirectories(cache);
            try (ZipOutputStream zip = new ZipOutputStream(
                    Files.newOutputStream(backup));
                 var walk = Files.walk(folder)) {
                for (Path file : walk.filter(Files::isRegularFile)
                        .toList()) {
                    zip.putNextEntry(new ZipEntry(folder.relativize(file)
                            .toString().replace('\\', '/')));
                    Files.copy(file, zip);
                    zip.closeEntry();
                }
            }
            notes.add("Backup padrao do mundo FFA criado: Cache/"
                    + config.arenaWorld() + ".zip");
        } catch (IOException ex) {
            notes.add("Backup do mundo FFA nao criado: "
                    + ex.getMessage());
        }
    }

    private void writeReport(Set<String> ready, Set<String> wanted) {
        try {
            Path report = context.dataFolder().toPath()
                    .resolve("profile-worlds-report.txt");
            List<String> lines = new ArrayList<>();
            lines.add("Mundos do perfil / profile worlds - "
                    + LocalDateTime.now());
            lines.add("Prontos / ready: " + ready);
            lines.add("Solicitados ao pacote / requested: " + wanted);
            lines.addAll(notes);
            lines.add("Mundo existente do dono nunca e sobrescrito; "
                    + "plataforma inventada so e substituida com "
                    + "prova + backup. / Owner worlds are never "
                    + "overwritten; invented platforms are only "
                    + "replaced with proof + backup.");
            Files.createDirectories(report.getParent());
            Files.write(report, lines, StandardCharsets.UTF_8);
        } catch (IOException ignored) { }
    }

    // ---- invented-platform proof (Marco 2/3) ----

    /**
     * Proof, not a guess: Marco config signature still in the
     * extension config, no player data, only the region files the
     * invented platform could generate, and the exact platform
     * blocks with no construction outside them. Any doubt = false
     * (preserve). The world is loaded only to inspect and unloaded
     * without saving before any replacement.
     */
    private boolean isInventedPlatform(String name, Path folder) {
        if (!name.equals(config.lobbyWorld())
                && !name.equals(config.arenaWorld()))
            return false;
        if (!config.inventedMarcoSignature()) return false;
        if (!inventedFileSignature(folder)) return false;
        World world = null;
        try {
            world = new WorldCreator(name).createWorld();
            if (world == null || !world.getPlayers().isEmpty())
                return false;
            boolean lobby = name.equals(config.lobbyWorld());
            return platformSignature(world, lobby);
        } catch (Throwable ex) {
            return false;
        } finally {
            if (world != null && world.getPlayers().isEmpty())
                Bukkit.unloadWorld(world, false);
        }
    }

    /** File-level part of the proof; pure and unit-tested. */
    static boolean inventedFileSignature(Path folder) {
        if (Files.isRegularFile(folder.resolve(MARKER))) return false;
        Path playerData = folder.resolve("playerdata");
        if (Files.isDirectory(playerData)) {
            try (var stream = Files.list(playerData)) {
                if (stream.findAny().isPresent()) return false;
            } catch (IOException e) {
                return false;
            }
        }
        Path region = folder.resolve("region");
        if (!Files.isDirectory(region)) return false;
        Set<String> allowed = Set.of("r.-1.-1.mca", "r.-1.0.mca",
                "r.0.-1.mca", "r.0.0.mca");
        try (var stream = Files.list(region)) {
            List<Path> files = stream.filter(path -> path.getFileName()
                    .toString().endsWith(".mca")).toList();
            return !files.isEmpty() && files.stream().allMatch(path ->
                    allowed.contains(path.getFileName().toString()));
        } catch (IOException e) {
            return false;
        }
    }

    /** Exact Marco platform: lobby stone bricks r12 / FFA smooth
     *  stone r24 + glass walls, both at y=64, nothing else built
     *  in the scanned box and no entities. */
    private boolean platformSignature(World world, boolean lobby) {
        int radius = lobby ? 12 : 24;
        Material floor = lobby ? Material.STONE_BRICKS
                : Material.SMOOTH_STONE;
        for (int x = -radius; x <= radius; x++)
            for (int z = -radius; z <= radius; z++)
                if (world.getBlockAt(x, 64, z).getType() != floor)
                    return false;
        if (!lobby)
            for (int x = -radius; x <= radius; x++)
                for (int z = -radius; z <= radius; z++)
                    if (Math.abs(x) == radius || Math.abs(z) == radius)
                        for (int wall = 1; wall <= 3; wall++)
                            if (world.getBlockAt(x, 64 + wall, z)
                                    .getType() != Material.GLASS)
                                return false;
        // No owner construction anywhere near the platform.
        for (int x = -40; x <= 40; x++)
            for (int z = -40; z <= 40; z++)
                for (int y = 60; y <= 80; y++) {
                    Material type = world.getBlockAt(x, y, z).getType();
                    if (type == Material.AIR
                            || type == Material.CAVE_AIR
                            || type == Material.VOID_AIR)
                        continue;
                    boolean platform = y == 64
                            && Math.abs(x) <= radius
                            && Math.abs(z) <= radius
                            && type == floor;
                    boolean wall = !lobby && y > 64 && y <= 67
                            && (Math.abs(x) == radius
                                    || Math.abs(z) == radius)
                            && Math.abs(x) <= radius
                            && Math.abs(z) <= radius
                            && type == Material.GLASS;
                    if (!platform && !wall) return false;
                }
        return world.getEntities().stream()
                .noneMatch(entity -> !(entity instanceof
                        org.bukkit.entity.Player));
    }

    // ---- download / extract (pure parts unit-tested) ----

    static void download(String address, Path destination)
            throws IOException {
        if (!address.toLowerCase(Locale.ROOT).startsWith("https://"))
            throw new IOException("pacote de mundos exige HTTPS / "
                    + "world pack requires HTTPS");
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection)
                    new URL(address).openConnection();
            connection.setInstanceFollowRedirects(true);
            connection.setConnectTimeout(15_000);
            connection.setReadTimeout(120_000);
            connection.setRequestProperty("User-Agent",
                    "BedWarsAndMinigames-WorldPack/1.0");
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300)
                throw new IOException("HTTP " + status
                        + " ao baixar o pacote de mundos");
            if (!"https".equalsIgnoreCase(
                    connection.getURL().getProtocol()))
                throw new IOException("pacote de mundos exige HTTPS");
            long declared = connection.getContentLengthLong();
            if (declared > MAX_PACK_BYTES)
                throw new IOException("pacote de mundos excede o "
                        + "limite de tamanho / size cap");
            long total = 0;
            try (InputStream input = new BufferedInputStream(
                    connection.getInputStream());
                 OutputStream output = Files.newOutputStream(
                         destination)) {
                byte[] buffer = new byte[65536];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    total += read;
                    if (total > MAX_PACK_BYTES)
                        throw new IOException("pacote de mundos "
                                + "excede o limite de tamanho");
                    output.write(buffer, 0, read);
                }
            }
            if (total == 0)
                throw new IOException("pacote de mundos vazio");
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    static String sha256(Path file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = Files.newInputStream(file)) {
            byte[] buffer = new byte[65536];
            int read;
            while ((read = input.read(buffer)) != -1)
                digest.update(buffer, 0, read);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    /**
     * Extracts only {@code wanted} worlds from the pack layout
     * ({@code world/dimensions/minecraft/<world>/...}, legacy
     * {@code world/<world>/...} also accepted) into
     * {@code staging/<world>/...}. Zip-slip entries abort the
     * whole extraction; nothing is written outside staging.
     */
    static Set<String> extractPack(Path pack, Path staging,
                                   Set<String> wanted)
            throws IOException {
        Set<String> extracted = new LinkedHashSet<>();
        Path stagingRoot = staging.toAbsolutePath().normalize();
        try (ZipInputStream zip = new ZipInputStream(
                new BufferedInputStream(Files.newInputStream(pack)))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                String[] parsed = parseEntry(entry.getName());
                if (parsed == null) continue;
                String world = parsed[0];
                String rest = parsed[1];
                if (!wanted.contains(world)) continue;
                Path target = stagingRoot.resolve(world).resolve(rest)
                        .normalize();
                if (!target.startsWith(stagingRoot.resolve(world)))
                    throw new IOException("entrada suspeita no pacote "
                            + "de mundos / zip-slip entry: "
                            + entry.getName());
                Files.createDirectories(target.getParent());
                try (OutputStream output = Files.newOutputStream(
                        target)) {
                    zip.transferTo(output);
                }
                extracted.add(world);
            }
        }
        return extracted;
    }

    /** {world, rest} or null for entries outside the pack layout. */
    static String[] parseEntry(String name) {
        String normalized = name.replace('\\', '/');
        String prefix = "world/dimensions/minecraft/";
        String rest;
        if (normalized.startsWith(prefix))
            rest = normalized.substring(prefix.length());
        else if (normalized.startsWith("world/"))
            rest = normalized.substring("world/".length());
        else {
            // Legacy pack layout: <world>/... at the zip root,
            // only for known profile worlds.
            int slash = normalized.indexOf('/');
            if (slash <= 0 || !PROFILE_WORLDS.contains(
                    normalized.substring(0, slash)))
                return null;
            rest = normalized;
        }
        int slash = rest.indexOf('/');
        if (slash <= 0 || slash == rest.length() - 1) return null;
        String world = rest.substring(0, slash);
        String tail = rest.substring(slash + 1);
        if (world.contains("..") || tail.isBlank()) return null;
        return new String[] {world, tail};
    }

    static void copyTree(Path from, Path to) throws IOException {
        try (var walk = Files.walk(from)) {
            for (Path path : walk.toList()) {
                Path target = to.resolve(from.relativize(path));
                if (Files.isDirectory(path))
                    Files.createDirectories(target);
                else {
                    Files.createDirectories(target.getParent());
                    Files.copy(path, target,
                            StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    static void deleteTree(Path root) throws IOException {
        if (root == null || !Files.exists(root)) return;
        try (var walk = Files.walk(root)) {
            for (Path path : walk.sorted((a, b) ->
                    b.getNameCount() - a.getNameCount()).toList())
                Files.deleteIfExists(path);
        }
    }
}
