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
    private volatile java.util.function.IntFunction<String> filesProvider = null;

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
        filesProvider = null;

        qbServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        qbServer.createContext("/api/v2/app/version", ex -> reply(ex, 200, "v5.0.0"));
        qbServer.createContext("/api/v2/torrents/add", ex -> {
            addBodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            reply(ex, 200, "Ok.");
        });
        qbServer.createContext("/api/v2/torrents/files", ex -> {
            int call = filesCalls.incrementAndGet();
            String body = filesProvider != null ? filesProvider.apply(call) : filesJson;
            reply(ex, 200, body);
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
        assertTrue(addBodies.get(0).contains("name=\"stopCondition\"\r\n\r\nNone") || addBodies.get(0).contains("stopCondition=None"),
                "torrent file should keep stopCondition=None");
        assertTrue(addBodies.get(0).contains("name=\"paused\"\r\n\r\ntrue") || addBodies.get(0).contains("paused=true"),
                "torrent file should start paused before rename");
        assertTrue(addBodies.get(0).contains("name=\"category\"\r\n\r\nani-rss") || addBodies.get(0).contains("category=ani-rss"),
                "torrent file should set category=ani-rss");

        StringBuilder afterRename = new StringBuilder("[");
        for (int i = 1; i <= 7; i++) {
            if (i > 1) afterRename.append(",");
            afterRename.append("{\"index\":").append(i - 1)
                    .append(",\"name\":\"[ToonsHub] 魂环 S01E0").append(i).append(".mkv\",\"size\":500000000,\"priority\":1}");
        }
        afterRename.append("]");
        String initialJson = batchFilesJson();
        String finalJson = afterRename.toString();
        filesProvider = call -> call == 1 ? initialJson : finalJson;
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
        assertTrue(addBodies.get(0).contains("stopCondition=MetadataReceived"),
                "magnet must stop once metadata arrives so extras/padding files do not download before rename");
        assertTrue(addBodies.get(0).contains("category=ani-rss"), "magnet must set category=ani-rss");

        qBittorrent qb = new qBittorrent(new DownloadService());
        TorrentsInfo ti = new TorrentsInfo().setHash(hash).setName("[ToonsHub] 魂环 第1季").setState(TorrentsStateEnum.metaDL);

        // Poll 1 & 2: metadata still missing -> rename returns false and keeps pending Ani cached.
        filesJson = "[]";
        assertFalse(qb.rename(ti));
        assertFalse(qb.rename(ti));
        assertNotNull(CollectionService.getPendingAni(hash));
        assertTrue(renamed.isEmpty());

        // Poll 3: metadata arrives, renameFile is sent, but qBittorrent's refreshed file list still lags on ep 7.
        // MUST return false, NOT call start(), and NOT clear pending cache.
        String initialBatch = batchFilesJson();
        StringBuilder partialRenamed = new StringBuilder("[");
        StringBuilder allRenamed = new StringBuilder("[");
        for (int i = 1; i <= 7; i++) {
            if (i > 1) {
                partialRenamed.append(",");
                allRenamed.append(",");
            }
            String nameP = i < 7 ? "[ToonsHub] 魂环 S01E0" + i + ".mkv"
                    : "SpiritCircle/[ToonsHub] Spirit Circle - 07 [CR][1080P][MKV].mkv";
            partialRenamed.append("{\"index\":").append(i - 1).append(",\"name\":\"").append(nameP).append("\",\"size\":500000000,\"priority\":1}");
            allRenamed.append("{\"index\":").append(i - 1).append(",\"name\":\"[ToonsHub] 魂环 S01E0").append(i).append(".mkv\",\"size\":500000000,\"priority\":1}");
        }
        partialRenamed.append("]");
        allRenamed.append("]");

        filesProvider = call -> switch (call) {
            case 3 -> initialBatch;
            case 4 -> partialRenamed.toString();
            default -> allRenamed.toString();
        };
        assertFalse(qb.rename(ti), "must wait for next tick if refreshed file list does not confirm all renamed targets");
        assertTrue(startedHashes.isEmpty(), "must not start before rename confirmation");
        assertNotNull(CollectionService.getPendingAni(hash), "must retain pending cache until rename confirmed");

        // Poll 4: refreshed file list confirms all 7 targets -> starts task and clears pending cache.
        assertTrue(qb.rename(ti));
        assertEquals(7, renamed.size());
        assertEquals(Set.of(7, 8), zeroPrioIds);
        assertEquals(List.of(hash), startedHashes);
        assertNull(CollectionService.getPendingAni(hash));
    }

    @Test
    void previewFiltersNonBitCometPaddingFilesAndNonMediaExtensions() {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("name", "BanngaiBatch");
        info.put("piece length", 16384L);
        info.put("pieces", new byte[20]);
        List<Map<String, Object>> files = new ArrayList<>();
        for (int i = 1; i <= 13; i++) {
            String ep = String.format("%02d", i);
            files.add(Map.of("length", 500_000_000L, "path", List.of("[Banngai] Demo - " + ep + " [1080P].mkv")));
            files.add(Map.of("length", 50_000L, "path", List.of("[Banngai] Demo - " + ep + " [1080P].sc.ass")));
            files.add(Map.of("length", 50_000L, "path", List.of("[Banngai] Demo - " + ep + " [1080P].tc.ass")));
        }
        // 40 real-style padding files WITHOUT the string "BitComet"
        for (int i = 0; i < 40; i++) {
            files.add(Map.of("length", 1024L, "path", List.of("_____padding_file_" + i + "_____")));
        }
        files.add(Map.of("length", 2048L, "path", List.of("readme.txt")));
        info.put("files", files);

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("info", info);
        String base64 = Base64.getEncoder().encodeToString(new Bencode(StandardCharsets.ISO_8859_1).encode(root));

        CollectionInfo col = new CollectionInfo()
                .setTorrent(base64)
                .setAni(createCollectionAni());

        List<ani.rss.entity.Item> preview = new CollectionService().preview(col);
        assertEquals(39, preview.size(), "must keep 13 mkv + 26 ass and drop all 40 padding files + readme.txt");
        assertTrue(preview.stream().noneMatch(it -> it.getTitle().contains("padding_file")));
    }
}
