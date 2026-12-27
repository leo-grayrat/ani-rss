package ani.rss.service;

import ani.rss.commons.MavenUtils;
import ani.rss.config.DefaultAniFactory;
import ani.rss.download.qBittorrent;
import ani.rss.entity.Ani;
import ani.rss.entity.CollectionInfo;
import ani.rss.entity.Config;
import ani.rss.entity.torrent.TorrentsInfo;
import ani.rss.enums.TorrentsStateEnum;
import ani.rss.util.other.ConfigUtil;
import ani.rss.util.other.TorrentUtil;
import com.dampcake.bencode.Bencode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class CollectionAsyncImportTest {
    @TempDir
    Path tempDir;

    private String originalConfigProp;
    private String originalHost;
    private String originalPassword;
    private String originalType;
    private Object originalDownload;
    private HttpServer qbServer;

    private final List<String> addBodies = new ArrayList<>();
    private final Map<String, String> renamed = new LinkedHashMap<>();
    private final Set<Integer> zeroPrioIds = new HashSet<>();
    private final List<String> startedHashes = new ArrayList<>();
    private final AtomicInteger filesCalls = new AtomicInteger(0);
    private volatile String filesJson = "[]";

    @BeforeEach
    void setUp() throws Exception {
        originalConfigProp = System.getProperty("CONFIG");
        System.setProperty("CONFIG", tempDir.toString());
        CollectionService.resetPendingCacheForTest();

        Field versionField = MavenUtils.class.getDeclaredField("version");
        versionField.setAccessible(true);
        versionField.set(null, "3.3.3");

        addBodies.clear();
        renamed.clear();
        zeroPrioIds.clear();
        startedHashes.clear();
        filesCalls.set(0);
        filesJson = "[]";

        qbServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        qbServer.createContext("/api/v2/app/version", ex -> reply(ex, 200, "v5.0.0"));
        qbServer.createContext("/api/v2/torrents/add", ex -> {
            addBodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            reply(ex, 200, "Ok.");
        });
        qbServer.createContext("/api/v2/torrents/files", ex -> {
            filesCalls.incrementAndGet();
            reply(ex, 200, filesJson);
        });
        qbServer.createContext("/api/v2/torrents/renameFile", ex -> {
            Map<String, String> form = parseForm(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            renamed.put(form.get("oldPath"), form.get("newPath"));
            reply(ex, 200, "");
        });
        qbServer.createContext("/api/v2/torrents/filePrio", ex -> {
            Map<String, String> form = parseForm(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if ("0".equals(form.get("priority"))) {
                zeroPrioIds.add(Integer.parseInt(form.get("id")));
            }
            reply(ex, 200, "");
        });
        qbServer.createContext("/api/v2/torrents/start", ex -> {
            Map<String, String> form = parseForm(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            startedHashes.add(form.get("hashes"));
            reply(ex, 200, "");
        });
        qbServer.start();

        Config c = ConfigUtil.CONFIG;
        originalHost = c.getDownloadToolHost();
        originalPassword = c.getDownloadToolPassword();
        originalType = c.getDownloadToolType();
        c.setDownloadToolType("qBittorrent")
                .setDownloadToolHost("http://127.0.0.1:" + qbServer.getAddress().getPort())
                .setDownloadToolPassword("qbt_test_key")
                .setDownloadPathTemplate(tempDir.resolve("media").toString());

        Field downloadField = TorrentUtil.class.getDeclaredField("DOWNLOAD");
        downloadField.setAccessible(true);
        originalDownload = downloadField.get(null);
        downloadField.set(null, new qBittorrent(new DownloadService()));
    }

    @AfterEach
    void tearDown() throws Exception {
        if (qbServer != null) qbServer.stop(0);
        CollectionService.resetPendingCacheForTest();

        Field downloadField = TorrentUtil.class.getDeclaredField("DOWNLOAD");
        downloadField.setAccessible(true);
        downloadField.set(null, originalDownload);

        ConfigUtil.CONFIG
                .setDownloadToolHost(originalHost)
                .setDownloadToolPassword(originalPassword)
                .setDownloadToolType(originalType);
        if (originalConfigProp == null) System.clearProperty("CONFIG");
        else System.setProperty("CONFIG", originalConfigProp);
    }

    private static void reply(com.sun.net.httpserver.HttpExchange ex, int status, String body) throws java.io.IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.sendResponseHeaders(status, bytes.length);
        ex.getResponseBody().write(bytes);
        ex.close();
    }

    private static Map<String, String> parseForm(String body) {
        Map<String, String> map = new HashMap<>();
        for (String pair : body.split("&")) {
            int idx = pair.indexOf('=');
            if (idx > 0) {
                map.put(URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8),
                        URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8));
            }
        }
        return map;
    }

    private static String batchFilesJson() {
        List<String> entries = new ArrayList<>();
        for (int i = 1; i <= 7; i++) {
            entries.add("{\"index\":" + (i - 1) + ",\"name\":\"SpiritCircle/[ToonsHub] Spirit Circle - 0" + i
                    + " [CR][1080P][MKV].mkv\",\"size\":500000000,\"priority\":1}");
        }
        entries.add("{\"index\":7,\"name\":\"SpiritCircle/NCOP.mkv\",\"size\":50000000,\"priority\":1}");
        entries.add("{\"index\":8,\"name\":\"SpiritCircle/Fonts/font.ttf\",\"size\":100000,\"priority\":1}");
        return "[" + String.join(",", entries) + "]";
    }

    private static String fakeTorrentBase64() {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("name", "SpiritCircle");
        info.put("piece length", 16384L);
        info.put("pieces", new byte[20]);
        List<Map<String, Object>> files = new ArrayList<>();
        for (int i = 1; i <= 7; i++) {
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("length", 500000000L);
            f.put("path", List.of("[ToonsHub] Spirit Circle - 0" + i + " [CR][1080P][MKV].mkv"));
            files.add(f);
        }
        info.put("files", files);
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("info", info);
        byte[] encoded = new Bencode(StandardCharsets.ISO_8859_1).encode(root);
        return Base64.getEncoder().encodeToString(encoded);
    }

    private Ani createCollectionAni() {
        return DefaultAniFactory.create()
                .setTitle("魂环")
                .setBgmUrl("")
                .setSeason(1)
                .setSubgroup("ToonsHub")
                .setCustomDownloadPathTemplate(tempDir.resolve("media/SpiritCircle").toString())
                .setOva(false)
                .setMatch(List.of())
                .setExclude(List.of("^(SPs?|CDs|Scans|PV|menu)/", "Fonts|NCED|NCOP|迷你动画"))
                .setGlobalExclude(false);
    }

    @Test
    void torrentBatchRenamesAllSevenEpisodesAndExcludesExtrasAsync() {
        String base64 = fakeTorrentBase64();
        CollectionInfo info = new CollectionInfo()
                .setTorrent(base64)
                .setAni(createCollectionAni());

        new CollectionService().startCollection(info);
        assertEquals(1, addBodies.size());

        filesJson = batchFilesJson();
        qBittorrent qb = new qBittorrent(new DownloadService());
        // Extract hash from pending cache via preview metadata
        byte[] raw = Base64.getDecoder().decode(base64);
        String hash;
        try {
            java.io.File tmp = java.io.File.createTempFile("col-", ".torrent");
            java.nio.file.Files.write(tmp.toPath(), raw);
            hash = ani.rss.util.other.TorrentMetadata.from(tmp).getHash();
            tmp.delete();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }

        TorrentsInfo ti = new TorrentsInfo().setHash(hash).setName("[ToonsHub] 魂环 第1季").setState(TorrentsStateEnum.stoppedDL);
        assertTrue(qb.rename(ti));

        assertEquals(7, renamed.size());
        for (int i = 1; i <= 7; i++) {
            String oldName = "SpiritCircle/[ToonsHub] Spirit Circle - 0" + i + " [CR][1080P][MKV].mkv";
            assertEquals("[ToonsHub] 魂环 S01E0" + i + ".mkv", renamed.get(oldName));
        }
        assertEquals(Set.of(7, 8), zeroPrioIds, "NCOP and Fonts must be set to priority=0");
        assertEquals(List.of(hash), startedHashes);
        assertNull(CollectionService.getPendingAni(hash), "pending cache entry should be cleared after rename");
    }

    @Test
    void magnetCollectionRetriesUntilMetadataArrivesThenRenamesAllSevenEpisodes() {
        String hash = "abcdef0123456789abcdef0123456789abcdef01";
        String magnet = "magnet:?xt=urn:btih:" + hash + "&dn=SpiritCircle";
        CollectionInfo info = new CollectionInfo()
                .setTorrentUrl(magnet)
                .setAni(createCollectionAni());

        new CollectionService().startCollection(info);
        assertEquals(1, addBodies.size());
        assertTrue(addBodies.get(0).contains("urls=magnet"));
        assertTrue(addBodies.get(0).contains("stopped=false"), "magnet must start immediately to fetch metadata");

        qBittorrent qb = new qBittorrent(new DownloadService());
        TorrentsInfo ti = new TorrentsInfo().setHash(hash).setName("[ToonsHub] 魂环 第1季").setState(TorrentsStateEnum.metaDL);

        // Poll 1 & 2: metadata still missing -> rename returns false and keeps pending Ani cached.
        filesJson = "[]";
        assertFalse(qb.rename(ti));
        assertFalse(qb.rename(ti));
        assertNotNull(CollectionService.getPendingAni(hash));
        assertTrue(renamed.isEmpty());

        // Poll 3: metadata arrives -> renames all 7 episodes, excludes extras, starts task.
        filesJson = batchFilesJson();
        assertTrue(qb.rename(ti));
        assertEquals(7, renamed.size());
        assertEquals(Set.of(7, 8), zeroPrioIds);
        assertEquals(List.of(hash), startedHashes);
        assertNull(CollectionService.getPendingAni(hash));
    }
}
