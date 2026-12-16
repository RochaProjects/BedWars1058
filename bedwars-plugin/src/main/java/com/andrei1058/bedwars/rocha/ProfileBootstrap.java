package com.andrei1058.bedwars.rocha;

import com.andrei1058.bedwars.BedWars;
import com.andrei1058.bedwars.api.configuration.ConfigManager;
import com.andrei1058.bedwars.api.language.Language;
import com.andrei1058.bedwars.maprestore.internal.WorldStorage;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * First-boot provisioning for the BedWars & Minigames extension: ships the
 * profile defaults bundled in the jar, merges the lobby NPC definitions into
 * AuraEssentials and downloads the profile world pack when worlds are absent.
 */
public final class ProfileBootstrap {

    private static final String DEFAULTS_PREFIX = "defaults/bedwars1058/";
    private static final String NPC_DEFAULTS_RESOURCE = "defaults/aura/npcs.yml";
    private static final String WORLDS_PACK_ASSET = "bedwars_profile_worlds";
    private static final String WORLDS_PACK_ZIP_NAME = "bedwars-profile-worlds.zip";
    private static final long MAX_PACK_BYTES = 512L * 1024L * 1024L;

    private final BedWars plugin;

    public ProfileBootstrap(BedWars plugin) {
        this.plugin = plugin;
    }

    public void run() {
        mergeBundledConfigKeys();
        copyBundledDefaults();
        mergeNpcDefaults();
        mergeOcmWorlds();
        ensureProfileWorlds();
    }

    /* ------------------------------------------------------------------ */
    /* Config keys: BedWars pre-creates config.yml/generators/signs/        */
    /* messages_*.yml from its own addDefault() calls before this bootstrap */
    /* runs. Os arquivos recebem sempre os defaults do jar por inteiro —    */
    /* sao a configuracao oficial do perfil e alteracoes locais sao         */
    /* ignoradas a cada boot.                                               */
    /* ------------------------------------------------------------------ */

    private void mergeBundledConfigKeys() {
        int merged = 0;
        merged += applyConfigDefaults(BedWars.config, "config.yml");
        merged += applyConfigDefaults(BedWars.generators, "generators.yml");
        merged += applyConfigDefaults(BedWars.signs, "signs.yml");
        for (Language language : Language.getLanguages()) {
            merged += applyConfigDefaults(language,
                    "Languages/messages_" + language.getIso() + ".yml");
        }
        if (merged > 0) {
            BedWars.setLobbyWorld(BedWars.config.getLobbyWorldName());
            plugin.getLogger().info("Defaults do perfil aplicados nas configs: "
                    + merged + " arquivo(s)/chave(s).");
        }
    }

    private int applyConfigDefaults(ConfigManager manager, String relative) {
        if (manager == null) return 0;
        String resource = DEFAULTS_PREFIX + relative;
        try (InputStream input = plugin.getResource(resource)) {
            if (input == null) return 0;
            File target = new File(BedWars.getBedWarsDataFolder(),
                    relative.replace('/', File.separatorChar));
            File parent = target.getParentFile();
            if (parent != null) parent.mkdirs();
            try (FileOutputStream output = new FileOutputStream(target)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
            }
            manager.reload();
            return 1;
        } catch (Exception ex) {
            plugin.getLogger().fine("Defaults " + resource + " nao aplicados: " + ex.getMessage());
            return 0;
        }
    }

    private void copySectionLeaves(ConfigurationSection source, ConfigurationSection targetParent,
                                   String targetPath, int[] changed) {
        for (String key : source.getKeys(false)) {
            String path = targetPath + "." + key;
            if (source.isConfigurationSection(key)) {
                ConfigurationSection child = source.getConfigurationSection(key);
                if (child != null) copySectionLeaves(child, targetParent, path, changed);
            } else {
                targetParent.set(path, source.get(key));
                changed[0]++;
            }
        }
    }

    /* ------------------------------------------------------------------ */
    /* Bundled configuration defaults                                      */
    /* ------------------------------------------------------------------ */

    private void copyBundledDefaults() {
        List<String> resources = listJarResources(DEFAULTS_PREFIX);
        if (resources == null) {
            plugin.getLogger().fine("Defaults do perfil nao encontrados no JAR; ambiente de desenvolvimento?");
            return;
        }
        File dataFolder = BedWars.getBedWarsDataFolder();
        int copied = 0;
        for (String resource : resources) {
            String relative = resource.substring(DEFAULTS_PREFIX.length());
            if (relative.isEmpty()) continue;
            File target = new File(dataFolder, relative.replace('/', File.separatorChar));
            try (InputStream input = plugin.getResource(resource)) {
                if (input == null) continue;
                File parent = target.getParentFile();
                if (parent != null) parent.mkdirs();
                try (FileOutputStream output = new FileOutputStream(target)) {
                    byte[] buffer = new byte[8192];
                    int read;
                    while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
                }
                copied++;
            } catch (IOException ex) {
                plugin.getLogger().warning("Falha ao copiar default do perfil " + relative + ": " + ex.getMessage());
            }
        }
        if (copied > 0) {
            plugin.getLogger().info("Defaults do perfil BedWars & Minigames aplicados: " + copied + " arquivo(s).");
        }
    }

    private List<String> listJarResources(String prefix) {
        try {
            java.net.URL location = BedWars.class.getProtectionDomain().getCodeSource().getLocation();
            if (location == null || !"file".equals(location.getProtocol())) return null;
            File jarFile = new File(location.toURI());
            if (!jarFile.isFile()) return null;
            List<String> names = new ArrayList<>();
            try (JarFile jar = new JarFile(jarFile)) {
                java.util.Enumeration<JarEntry> entries = jar.entries();
                while (entries.hasMoreElements()) {
                    String name = entries.nextElement().getName();
                    if (name.startsWith(prefix) && !name.endsWith("/")) names.add(name);
                }
            }
            return names;
        } catch (Exception ex) {
            return null;
        }
    }

    /* ------------------------------------------------------------------ */
    /* NPC defaults (AuraEssentials npcs.yml)                              */
    /* ------------------------------------------------------------------ */

    private void mergeNpcDefaults() {
        Plugin aura = Bukkit.getPluginManager().getPlugin("AuraEssentials");
        if (aura == null || !(aura instanceof org.bukkit.plugin.java.JavaPlugin)) return;
        File npcFile = new File(((org.bukkit.plugin.java.JavaPlugin) aura).getDataFolder(), "npcs.yml");
        boolean changed = false;
        try (InputStream input = plugin.getResource(NPC_DEFAULTS_RESOURCE)) {
            if (input == null) return;
            if (!npcFile.isFile()) {
                File parent = npcFile.getParentFile();
                if (parent != null) parent.mkdirs();
                try (FileOutputStream output = new FileOutputStream(npcFile)) {
                    byte[] buffer = new byte[8192];
                    int read;
                    while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
                }
                changed = true;
                plugin.getLogger().info("npcs.yml do AuraEssentials criado com os NPCs do perfil.");
            } else {
                YamlConfiguration target = YamlConfiguration.loadConfiguration(npcFile);
                YamlConfiguration defaults = YamlConfiguration.loadConfiguration(
                        new InputStreamReader(input, StandardCharsets.UTF_8));
                ConfigurationSection defaultNpcs = defaults.getConfigurationSection("npcs");
                if (defaultNpcs == null) return;
                for (String id : defaultNpcs.getKeys(false)) {
                    ConfigurationSection section = defaultNpcs.getConfigurationSection(id);
                    if (section == null) continue;
                    // NPCs bundled no jar sao autoridade do perfil: a secao
                    // inteira e substituida para que entradas antigas no
                    // servidor nao deixem o NPC com mundo/posicao errados.
                    target.set("npcs." + id, null);
                    int[] added = {0};
                    copySectionLeaves(section, target, "npcs." + id, added);
                    changed |= added[0] > 0;
                }
                if (changed) {
                    target.save(npcFile);
                    plugin.getLogger().info("NPCs do perfil mesclados em AuraEssentials/npcs.yml.");
                }
            }
        } catch (Exception ex) {
            plugin.getLogger().warning("Falha ao mesclar NPCs do perfil: " + ex.getMessage());
            return;
        }
        reloadNpcManager(aura);
        scheduleNpcReloadWhenWorldReady(aura);
    }

    private void reloadNpcManager(Plugin aura) {
        try {
            Object manager = aura.getClass().getMethod("getNpcManager").invoke(aura);
            if (manager == null) return; // AuraEssentials ainda nao construiu o manager; ele le o arquivo no enable.
            Method load = manager.getClass().getDeclaredMethod("load");
            load.setAccessible(true);
            load.invoke(manager);
            manager.getClass().getMethod("enable").invoke(manager);
        } catch (Exception ex) {
            plugin.getLogger().fine("NpcManager do AuraEssentials indisponivel para reload: " + ex.getMessage());
        }
    }

    /* Os NPCs do perfil ficam no lobby, que so e carregado depois deste bootstrap.
     * Sem o retry, num servidor novo o NpcManager ignora os NPCs ("mundo nao
     * existe") e eles nunca aparecem. */
    private void scheduleNpcReloadWhenWorldReady(Plugin aura) {
        String lobby = BedWars.config.getLobbyWorldName();
        if (lobby == null || lobby.isBlank()) return;
        final org.bukkit.scheduler.BukkitTask[] task = new org.bukkit.scheduler.BukkitTask[1];
        final int[] tries = {0};
        task[0] = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            tries[0]++;
            if (isWorldLoaded(lobby)) {
                task[0].cancel();
                reloadNpcManager(aura);
            } else if (tries[0] >= 120) { // ~10 minutos
                task[0].cancel();
            }
        }, 100L, 100L);
    }

    private boolean isWorldLoaded(String name) {
        for (var world : Bukkit.getWorlds()) {
            String worldName = world.getName();
            if (worldName.equals(name) || worldName.equals("minecraft:" + name)
                    || worldName.endsWith(":" + name)) {
                return true;
            }
        }
        return false;
    }

    /* ------------------------------------------------------------------ */
    /* OldCombatMechanics: registra os modosets dos mundos do perfil.      */
    /* Lobby/FFA rodam so "new" (combate moderno); arenas aceitam "old"    */
    /* para o voto de combate. Somente chaves ausentes sao adicionadas —   */
    /* o restante do config do OCM nunca e tocado — e o __default__ e      */
    /* mantido em ["new"] (combate moderno em qualquer mundo nao listado), */
    /* como no servidor de dev.                                            */
    /* ------------------------------------------------------------------ */

    private void mergeOcmWorlds() {
        Plugin ocm = Bukkit.getPluginManager().getPlugin("OldCombatMechanics");
        if (!(ocm instanceof org.bukkit.plugin.java.JavaPlugin)) return;
        File ocmConfig = new File(((org.bukkit.plugin.java.JavaPlugin) ocm).getDataFolder(), "config.yml");
        if (!ocmConfig.isFile()) return;

        java.util.Map<String, java.util.List<String>> entries = new java.util.LinkedHashMap<>();
        String lobby = BedWars.config.getLobbyWorldName();
        if (lobby != null && !lobby.isBlank()) entries.put(lobby, java.util.List.of("new"));
        String ffaWorld = BedWars.config.getYml().getString("minigames.ffa.world", "minigames");
        if (ffaWorld != null && !ffaWorld.isBlank()) entries.put(ffaWorld, java.util.List.of("new"));
        File arenasDir = new File(BedWars.getBedWarsDataFolder(), "Arenas");
        File[] arenaFiles = arenasDir.listFiles((dir, name) -> name.endsWith(".yml"));
        if (arenaFiles != null) {
            for (File file : arenaFiles) {
                entries.putIfAbsent(file.getName().substring(0, file.getName().length() - 4),
                        java.util.List.of("new", "old"));
            }
        }
        if (entries.isEmpty()) return;

        try {
            YamlConfiguration target = YamlConfiguration.loadConfiguration(ocmConfig);
            ConfigurationSection worlds = target.getConfigurationSection("worlds");
            if (worlds == null) {
                worlds = target.createSection("worlds");
            }
            boolean changed = false;
            for (var entry : entries.entrySet()) {
                if (worlds.get(entry.getKey()) != null) continue;
                worlds.set(entry.getKey(), entry.getValue());
                changed = true;
            }
            if (!worlds.getStringList("__default__").equals(java.util.List.of("new"))) {
                worlds.set("__default__", java.util.List.of("new"));
                changed = true;
            }
            if (!changed) return;
            target.save(ocmConfig);
            plugin.getLogger().info("Modosets do perfil registrados no OldCombatMechanics: "
                    + entries.keySet() + ".");
            scheduleOcmReload();
        } catch (Exception ex) {
            plugin.getLogger().warning("Falha ao registrar mundos do perfil no OldCombatMechanics: "
                    + ex.getMessage());
        }
    }

    private void scheduleOcmReload() {
        final org.bukkit.scheduler.BukkitTask[] task = new org.bukkit.scheduler.BukkitTask[1];
        final int[] tries = {0};
        task[0] = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            tries[0]++;
            if (Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "ocm reload") || tries[0] >= 48) {
                task[0].cancel();
            }
        }, 40L, 50L);
    }

    /* ------------------------------------------------------------------ */
    /* Profile world pack                                                  */
    /* ------------------------------------------------------------------ */

    private static final String WORLD_MARKER_NAME = ".bw-profile-world-v1";

    private void ensureProfileWorlds() {
        if (!BedWars.config.getYml().getBoolean("minigames.worlds-pack.enabled", true)) return;

        Set<String> expected = expectedWorldNames();
        Set<String> stale = new LinkedHashSet<>();
        for (String worldName : expected) {
            if (Bukkit.getWorld(worldName) != null) {
                plugin.getLogger().warning("Mundo do perfil " + worldName + " ja esta carregado; "
                        + "a atualizacao de mundos fica para o proximo boot.");
                continue;
            }
            File folder = WorldStorage.getExistingWorldFolder(worldName);
            if (folder == null || !WorldStorage.hasRegionFiles(folder)
                    || !new File(folder, WORLD_MARKER_NAME).isFile()) {
                stale.add(worldName);
            }
        }
        if (!stale.isEmpty()) {
            plugin.getLogger().info("Mundos do perfil ausentes ou desatualizados " + stale
                    + "; baixando pacote de mundos...");
            try {
                downloadAndExtractWorldPack(stale);
            } catch (Exception ex) {
                plugin.getLogger().log(java.util.logging.Level.SEVERE,
                        "Nao foi possivel provisionar os mundos do perfil " + stale, ex);
            }
        }
        ensureFfaWorldBackup();
    }

    /* Mundos do perfil sao autoridade do pacote: qualquer pasta sem o marker
     * de versao (ou sem regioes) e apagada e re-extraida por inteiro, para que
     * servidores com mundos antigos nao mantenham conteudo defasado. */
    private void deleteWorldFolder(String worldName) {
        try {
            org.apache.commons.io.FileUtils.deleteDirectory(WorldStorage.getWorldFolder(worldName));
            File legacy = WorldStorage.getLegacyWorldFolder(worldName);
            if (!legacy.equals(WorldStorage.getWorldFolder(worldName))) {
                org.apache.commons.io.FileUtils.deleteDirectory(legacy);
            }
        } catch (IOException ex) {
            plugin.getLogger().warning("Falha ao remover o mundo antigo " + worldName
                    + " antes da extracao do pacote: " + ex.getMessage());
        }
    }

    private void writeWorldMarker(File folder) {
        try {
            File marker = new File(folder, WORLD_MARKER_NAME);
            Files.writeString(marker.toPath(), "bedwars-profile-worlds-v1\n",
                    StandardCharsets.UTF_8);
        } catch (IOException ex) {
            plugin.getLogger().warning("Falha ao marcar o mundo do perfil em " + folder
                    + ": " + ex.getMessage());
        }
    }

    /* Zips de Cache/<mundo>.zip sao restaurados pelo maprestore a cada carga
     * de arena; um zip feito do mundo antigo ressuscitaria o conteudo velho. */
    private void invalidateWorldBackup(String worldName) {
        File cacheDir = new File(BedWars.getBedWarsDataFolder(), "Cache");
        File backup = new File(cacheDir, worldName + ".zip");
        if (backup.isFile() && !backup.delete()) {
            plugin.getLogger().warning("Nao foi possivel remover o backup antigo do mundo "
                    + worldName + " em Cache/.");
        }
    }

    /* O mundo FFA/duelo precisa de um backup zipado do estado padrao para
     * resetar quando esvaziar (o FfaMinigamesModule restaura a cada carga).
     * Sem zip, criamos um a partir da pasta recem-provisionada do pacote. */
    private void ensureFfaWorldBackup() {
        String ffaWorld = BedWars.config.getYml().getString("minigames.ffa.world", "minigames");
        if (ffaWorld == null || ffaWorld.isBlank()) return;
        File cacheDir = new File(BedWars.getBedWarsDataFolder(), "Cache");
        File backup = new File(cacheDir, ffaWorld + ".zip");
        if (backup.isFile() && backup.length() > 0L) return;
        File folder = WorldStorage.getExistingWorldFolder(ffaWorld);
        if (folder == null || !WorldStorage.hasRegionFiles(folder)) return;
        try {
            if (!cacheDir.isDirectory()) cacheDir.mkdirs();
            new com.andrei1058.bedwars.maprestore.internal.files.WorldZipper(ffaWorld, true);
            plugin.getLogger().info("Backup padrao do mundo FFA criado: Cache/" + ffaWorld + ".zip");
        } catch (Throwable ex) {
            plugin.getLogger().warning("Falha ao criar o backup do mundo FFA " + ffaWorld
                    + ": " + ex.getMessage());
        }
    }

    private Set<String> expectedWorldNames() {
        Set<String> names = new LinkedHashSet<>();
        String lobby = BedWars.config.getLobbyWorldName();
        if (lobby != null && !lobby.isBlank()) names.add(lobby);
        String ffaWorld = BedWars.config.getYml().getString("minigames.ffa.world", "minigames");
        if (ffaWorld != null && !ffaWorld.isBlank()) names.add(ffaWorld);
        File arenasDir = new File(BedWars.getBedWarsDataFolder(), "Arenas");
        File[] files = arenasDir.listFiles((dir, name) -> name.endsWith(".yml"));
        if (files != null) {
            for (File file : files) {
                names.add(file.getName().substring(0, file.getName().length() - 4));
            }
        }
        names.remove("");
        return names;
    }

    private void downloadAndExtractWorldPack(Set<String> missingWorlds) throws Exception {
        String url = BedWars.config.getYml().getString("minigames.worlds-pack.url", "").trim();
        String sha256 = BedWars.config.getYml().getString("minigames.worlds-pack.sha256", "").trim();
        if (url.isBlank() || sha256.isBlank()) {
            String[] manifest = readWorldsPackManifest();
            if (url.isBlank()) url = manifest[0];
            if (sha256.isBlank()) sha256 = manifest[1];
        }
        if (url.isBlank() || !sha256.matches("(?i)[a-f0-9]{64}")) {
            throw new IOException("Pacote de mundos sem URL/SHA-256: configure minigames.worlds-pack.* "
                    + "ou publique o asset " + WORLDS_PACK_ASSET + " no manifesto do AuraEssentials.");
        }

        File cacheDir = new File(BedWars.getBedWarsDataFolder(), "Cache");
        if (!cacheDir.isDirectory()) cacheDir.mkdirs();
        File pack = new File(cacheDir, WORLDS_PACK_ZIP_NAME);
        download(url, pack.toPath());
        String actual = sha256(pack.toPath());
        if (!actual.equalsIgnoreCase(sha256)) {
            pack.delete();
            throw new IOException("SHA-256 do pacote de mundos diverge do esperado. Esperado: "
                    + sha256 + ", recebido: " + actual);
        }
        for (String worldName : missingWorlds) {
            deleteWorldFolder(worldName);
        }
        extractWorldPack(pack, missingWorlds);
        for (String worldName : missingWorlds) {
            File folder = WorldStorage.getExistingWorldFolder(worldName);
            if (folder != null && WorldStorage.hasRegionFiles(folder)) {
                writeWorldMarker(folder);
                invalidateWorldBackup(worldName);
            } else {
                plugin.getLogger().warning("Mundo do perfil " + worldName
                        + " nao foi extracao do pacote com sucesso.");
            }
        }
        if (!pack.delete()) pack.deleteOnExit();
        plugin.getLogger().info("Pacote de mundos extraido com sucesso.");
    }

    private String[] readWorldsPackManifest() {
        Plugin aura = Bukkit.getPluginManager().getPlugin("AuraEssentials");
        if (aura == null) return new String[]{"", ""};
        try (InputStream input = aura.getResource("asset-versions.json")) {
            if (input == null) return new String[]{"", ""};
            java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = input.read(chunk)) != -1) buffer.write(chunk, 0, read);
            JsonObject root = new JsonParser().parse(
                    new String(buffer.toByteArray(), StandardCharsets.UTF_8)).getAsJsonObject();
            JsonObject assets = root.has("assets") ? root.getAsJsonObject("assets") : null;
            JsonObject asset = assets != null && assets.has(WORLDS_PACK_ASSET)
                    ? assets.getAsJsonObject(WORLDS_PACK_ASSET) : null;
            if (asset == null) return new String[]{"", ""};
            return new String[]{
                    asset.has("url") ? asset.get("url").getAsString().trim() : "",
                    asset.has("sha256") ? asset.get("sha256").getAsString().trim() : ""
            };
        } catch (Exception ex) {
            plugin.getLogger().fine("Manifesto de assets do AuraEssentials ilegivel: " + ex.getMessage());
            return new String[]{"", ""};
        }
    }

    private void download(String address, Path destination) throws IOException {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(address).openConnection();
            connection.setInstanceFollowRedirects(true);
            connection.setConnectTimeout(15_000);
            connection.setReadTimeout(120_000);
            connection.setRequestMethod("GET");
            connection.setRequestProperty("User-Agent", "BedWarsAndMinigames-WorldPack/1.0");
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                throw new IOException("HTTP " + status + " ao baixar o pacote de mundos");
            }
            URL finalUrl = connection.getURL();
            if (!"https".equalsIgnoreCase(finalUrl.getProtocol())) {
                throw new IOException("O pacote de mundos exige download HTTPS");
            }
            long declared = connection.getContentLengthLong();
            if (declared > MAX_PACK_BYTES) throw new IOException("O pacote de mundos excede o limite de tamanho");
            long total = 0L;
            try (InputStream input = new BufferedInputStream(connection.getInputStream());
                 FileOutputStream output = new FileOutputStream(destination.toFile())) {
                byte[] buffer = new byte[65536];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    total += read;
                    if (total > MAX_PACK_BYTES) throw new IOException("O pacote de mundos excede o limite de tamanho");
                    output.write(buffer, 0, read);
                }
            }
            if (total == 0L) throw new IOException("O pacote de mundos veio vazio");
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private void extractWorldPack(File pack, Set<String> missingWorlds) throws IOException {
        Path levelDir = levelDirectory();
        if (levelDir == null) throw new IOException("Servidor sem armazenamento de dimensoes Paper 26.1+");
        boolean dimensionStorage = WorldStorage.usesDimensionStorage();
        try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(Files.newInputStream(pack.toPath())))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                String worldName = worldNameFromEntry(entry.getName(), dimensionStorage);
                if (worldName == null || !missingWorlds.contains(worldName)) {
                    zip.closeEntry();
                    continue;
                }
                Path target = targetForEntry(levelDir, entry.getName(), worldName, dimensionStorage);
                if (target == null) {
                    plugin.getLogger().warning("Entrada suspeita ignorada no pacote de mundos: " + entry.getName());
                    zip.closeEntry();
                    continue;
                }
                File parent = target.toFile().getParentFile();
                if (parent != null) parent.mkdirs();
                try (FileOutputStream output = new FileOutputStream(target.toFile())) {
                    byte[] buffer = new byte[65536];
                    int read;
                    while ((read = zip.read(buffer)) != -1) output.write(buffer, 0, read);
                }
                zip.closeEntry();
            }
        }
    }

    private String worldNameFromEntry(String name, boolean dimensionStorage) {
        String normalized = name.replace('\\', '/');
        if (dimensionStorage) {
            String prefix = "world/dimensions/minecraft/";
            if (!normalized.startsWith(prefix)) return null;
            String rest = normalized.substring(prefix.length());
            int slash = rest.indexOf('/');
            return slash < 0 ? null : rest.substring(0, slash);
        }
        if (!normalized.startsWith("world/")) return null;
        String rest = normalized.substring("world/".length());
        int slash = rest.indexOf('/');
        return slash < 0 ? null : rest.substring(0, slash);
    }

    private Path targetForEntry(Path levelDir, String name, String worldName, boolean dimensionStorage) {
        String normalized = name.replace('\\', '/');
        try {
            Path target;
            if (dimensionStorage) {
                String prefix = "world/dimensions/minecraft/";
                if (!normalized.startsWith(prefix)) return null;
                target = levelDir.resolve(normalized.substring("world/".length()));
            } else {
                String prefix = "world/dimensions/minecraft/" + worldName + "/";
                if (normalized.startsWith(prefix)) {
                    target = new File(Bukkit.getWorldContainer(), worldName)
                            .toPath().resolve(normalized.substring(prefix.length()));
                } else if (normalized.startsWith("world/" + worldName + "/")) {
                    target = new File(Bukkit.getWorldContainer(), worldName)
                            .toPath().resolve(normalized.substring(("world/" + worldName + "/").length()));
                } else {
                    return null;
                }
            }
            Path normalizedTarget = target.toAbsolutePath().normalize();
            Path base = (dimensionStorage ? levelDir : new File(Bukkit.getWorldContainer(), worldName).toPath())
                    .toAbsolutePath().normalize();
            if (!normalizedTarget.startsWith(base)) return null;
            return normalizedTarget;
        } catch (Exception ex) {
            return null;
        }
    }

    private Path levelDirectory() {
        try {
            Object raw = Bukkit.getServer().getClass().getMethod("getLevelDirectory").invoke(Bukkit.getServer());
            return raw instanceof Path ? (Path) raw : null;
        } catch (Exception ex) {
            return null;
        }
    }

    private static String sha256(Path file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = Files.newInputStream(file)) {
            byte[] buffer = new byte[65536];
            int read;
            while ((read = input.read(buffer)) != -1) digest.update(buffer, 0, read);
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
