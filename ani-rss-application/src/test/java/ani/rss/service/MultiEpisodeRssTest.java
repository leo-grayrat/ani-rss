package ani.rss.service;

import ani.rss.commons.MavenUtils;
import ani.rss.config.DefaultAniFactory;
import ani.rss.download.qBittorrent;
import ani.rss.entity.Ani;
import ani.rss.entity.Config;
import ani.rss.entity.Item;
import ani.rss.entity.torrent.TorrentsInfo;
import ani.rss.enums.TorrentsStateEnum;
import ani.rss.util.other.AniUtil;
import ani.rss.util.other.ConfigUtil;
import ani.rss.util.other.ItemsUtil;
import ani.rss.util.other.RenameUtil;
import ani.rss.util.other.TorrentUtil;
import cn.hutool.core.util.ReUtil;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class MultiEpisodeRssTest {
    @TempDir
    Path tempDir;

    private String originalConfigProp;
    private String originalHost;
    private String originalPassword;
    private String originalType;
    private String originalTemplate;
    private Object originalDownload;
    private HttpServer qbServer;

    private final Map<String, String> renamed = new LinkedHashMap<>();
    private final Set<Integer> zeroPrioIds = new HashSet<>();
    private final List<String> startedHashes = new ArrayList<>();
    private volatile String filesJson = "[]";

    @BeforeEach
    void setUp() throws Exception {
        originalConfigProp = System.getProperty("CONFIG");
        System.setProperty("CONFIG", tempDir.toString());

        Field versionField = MavenUtils.class.getDeclaredField("version");
        versionField.setAccessible(true);
        versionField.set(null, "3.3.3");

        renamed.clear();
        zeroPrioIds.clear();
        startedHashes.clear();
        filesJson = "[]";
        AniUtil.ANI_LIST.clear();

        qbServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        qbServer.createContext("/api/v2/torrents/files", ex -> reply(ex, 200, filesJson));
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
        originalTemplate = c.getDownloadPathTemplate();
        c.setDownloadToolType("qBittorrent")
                .setDownloadToolHost("http://127.0.0.1:" + qbServer.getAddress().getPort())
                .setDownloadToolPassword("qbt_test_key")
                .setDownloadPathTemplate(tempDir.resolve("media").toString())
                .setStandbyRss(false)
                .setOmit(true);

        Field downloadField = TorrentUtil.class.getDeclaredField("DOWNLOAD");
        downloadField.setAccessible(true);
        originalDownload = downloadField.get(null);
        downloadField.set(null, new qBittorrent(new DownloadService()));
    }

    @AfterEach
    void tearDown() throws Exception {
        if (qbServer != null) qbServer.stop(0);
        AniUtil.ANI_LIST.clear();

        Field downloadField = TorrentUtil.class.getDeclaredField("DOWNLOAD");
        downloadField.setAccessible(true);
        downloadField.set(null, originalDownload);

        ConfigUtil.CONFIG
                .setDownloadToolHost(originalHost)
                .setDownloadToolPassword(originalPassword)
                .setDownloadToolType(originalType)
                .setDownloadPathTemplate(originalTemplate);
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

    private Ani createAni(String title, String subgroup) {
        return DefaultAniFactory.create()
                .setId("multi-demo")
                .setTitle(title)
                .setBgmUrl("https://bgm.tv/subject/12345")
                .setSubgroup(subgroup)
                .setSeason(1)
                .setOva(false)
                .setOmit(true)
                .setMatch(List.of())
                .setExclude(List.of())
                .setGlobalExclude(false);
    }

    @Test
    void defaultExcludeAllowsRangeTitlesWhileExplicitRuleStillBlocks() {
        List<String> aniDefaults = DefaultAniFactory.create().getExclude();
        List<String> configDefaults = ani.rss.config.DefaultConfigFactory.create().getExclude();
        String batch = "[ToonsHub] 魂环 / Spirit Circle - 01-07 [CR][1080P][CHS&CHT&EN][MKV][Batch]";
        String doubleEp = "【澄空学园&动漫国字幕组】★10月新番[幻想水浒传][06-07][1080P][简体][MP4]";
        assertFalse(aniDefaults.stream().anyMatch(r -> ReUtil.contains(r, batch)));
        assertFalse(aniDefaults.stream().anyMatch(r -> ReUtil.contains(r, doubleEp)));
        assertFalse(configDefaults.stream().anyMatch(r -> ReUtil.contains(r, batch)));
        assertFalse(configDefaults.stream().anyMatch(r -> ReUtil.contains(r, doubleEp)));
        // Users who explicitly keep \d-\d still get it honored
        assertTrue(ReUtil.contains("\\d-\\d", batch));
        assertTrue(ReUtil.contains("\\d-\\d", doubleEp));
    }

    @Test
    void parsesContinuousIntegerRangesAndRejectsNonContinuousOrSpecial() {
        assertArrayEquals(new int[]{1, 7}, RenameUtil.extractRange(
                "[ToonsHub] 魂环 / Spirit Circle - 01-07 [CR][1080P][CHS&CHT&EN][MKV][Batch]"));
        assertArrayEquals(new int[]{6, 7}, RenameUtil.extractRange(
                "【澄空学园&动漫国字幕组】★10月新番[幻想水浒传][06-07][1080P][简体][MP4]"));
        assertArrayEquals(new int[]{11, 12}, RenameUtil.extractRange("[Group] Demo [11-12 End][1080P]"));
        assertArrayEquals(new int[]{1, 12}, RenameUtil.extractRange("[Group] Demo [01-12][1080P]"));
        assertArrayEquals(new int[]{1, 12}, RenameUtil.extractRange("[Group] Demo [01~12 END][1080P]"));
        assertArrayEquals(new int[]{1, 12}, RenameUtil.extractRange("[Group] Demo [01-12 修正合集][1080P]"));

        // Strictly reject out-of-scope formats
        assertNull(RenameUtil.extractRange("[Group] Demo [02,04][1080P]"));
        assertNull(RenameUtil.extractRange("[Group] Demo [16&17][1080P]"));
        assertNull(RenameUtil.extractRange("[Group] Demo [04-05.5][1080P]"));
        assertNull(RenameUtil.extractRange("[Group] Demo [01-12+OVA][1080P]"));
        assertNull(RenameUtil.extractRange("[Group] Demo [2024-2025][1080P]"));
        assertNull(RenameUtil.extractRange("[Group] Demo [1920x1080]"));
        assertNull(RenameUtil.extractRange("[Group] Demo [12-01][1080P]"));
    }

    @Test
    void countsCoveredEpisodesInOmitAndCurrentEpisodeNumber() {
        Ani ani = createAni("Demo", "Group");
        Item e1 = new Item().setTitle("[Group] Demo [01][1080P]").setSubgroup("Group").setMaster(true);
        Item e23 = new Item().setTitle("[Group] Demo [02-03][1080P]").setSubgroup("Group").setMaster(true);
        Item e4 = new Item().setTitle("[Group] Demo [04][1080P]").setSubgroup("Group").setMaster(true);
        assertTrue(RenameUtil.rename(ani, e1));
        assertTrue(RenameUtil.rename(ani, e23));
        assertTrue(RenameUtil.rename(ani, e4));

        assertEquals(List.of(2.0, 3.0), e23.coveredEpisodes());
        assertEquals("[Group] Demo S01E02-E03", e23.getReName());
        assertTrue(ItemsUtil.omitList(ani, List.of(e1, e23, e4)).isEmpty());
        assertEquals(4, ItemsUtil.currentEpisodeNumber(ani, List.of(e1, e23, e4)));
    }

    @Test
    void singleMergedDoubleEpisodeRenamesToMultiEpisodeFormat() {
        Ani ani = createAni("幻想水浒传", "澄空");
        AniUtil.ANI_LIST.add(ani);
        String savePath = new DownloadService().getDownloadPath(ani);

        Item item = new Item().setTitle("【澄空学园&动漫国字幕组】★10月新番[幻想水浒传][06-07][1080P][简体][MP4]").setSubgroup("澄空");
        assertTrue(RenameUtil.rename(ani, item));
        assertEquals("[澄空] 幻想水浒传 S01E06-E07", item.getReName());

        filesJson = "[{\"index\":0,\"name\":\"ep06-07.mp4\",\"size\":900000000,\"priority\":1}]";
        TorrentsInfo ti = new TorrentsInfo()
                .setHash("1111111111111111111111111111111111111111")
                .setName(item.getReName())
                .setSavePath(savePath)
                .setState(TorrentsStateEnum.stoppedDL);
        ti.setFilesSupplier(() -> List.of("[澄空] 幻想水浒传 S01E06-E07.mp4"));

        assertTrue(new qBittorrent(new DownloadService()).rename(ti));
        assertEquals("[澄空] 幻想水浒传 S01E06-E07.mp4", renamed.get("ep06-07.mp4"));
        assertTrue(zeroPrioIds.isEmpty());
    }

    @Test
    void twoFileDoubleEpisodeRenamesBothWithoutCancellingSecondFile() {
        Ani ani = createAni("幻想水浒传", "澄空");
        AniUtil.ANI_LIST.add(ani);
        String savePath = new DownloadService().getDownloadPath(ani);

        filesJson = "["
                + "{\"index\":0,\"name\":\"[澄空] 幻想水浒传 [06][1080P].mkv\",\"size\":500000000,\"priority\":1},"
                + "{\"index\":1,\"name\":\"[澄空] 幻想水浒传 [07][1080P].mkv\",\"size\":500000000,\"priority\":1}"
                + "]";
        TorrentsInfo ti = new TorrentsInfo()
                .setHash("2222222222222222222222222222222222222222")
                .setName("[澄空] 幻想水浒传 S01E06-E07")
                .setSavePath(savePath)
                .setState(TorrentsStateEnum.stoppedDL);

        assertTrue(new qBittorrent(new DownloadService()).rename(ti));
        assertEquals("[澄空] 幻想水浒传 S01E06.mkv", renamed.get("[澄空] 幻想水浒传 [06][1080P].mkv"));
        assertEquals("[澄空] 幻想水浒传 S01E07.mkv", renamed.get("[澄空] 幻想水浒传 [07][1080P].mkv"));
        assertTrue(zeroPrioIds.isEmpty());
    }

    @Test
    void sevenFileBatchRenamesAllAndFillsOnlyMissingEpisodes() throws Exception {
        Ani ani = createAni("魂环", "ToonsHub");
        AniUtil.ANI_LIST.add(ani);
        String savePath = new DownloadService().getDownloadPath(ani);
        Files.createDirectories(Path.of(savePath));

        // Existing episodes 1, 2, 3, 5, 6 already on disk -> only 4 and 7 should download.
        for (int ep : new int[]{1, 2, 3, 5, 6}) {
            Files.writeString(Path.of(savePath, "[ToonsHub] 魂环 S01E0" + ep + ".mkv"), "existing");
        }

        List<String> entries = new ArrayList<>();
        for (int i = 1; i <= 7; i++) {
            entries.add("{\"index\":" + (i - 1) + ",\"name\":\"SpiritCircle/[ToonsHub] Spirit Circle - 0" + i
                    + " [CR][1080P][MKV].mkv\",\"size\":500000000,\"priority\":1}");
        }
        entries.add("{\"index\":7,\"name\":\"SpiritCircle/NCOP.mkv\",\"size\":50000000,\"priority\":1}");
        filesJson = "[" + String.join(",", entries) + "]";

        TorrentsInfo ti = new TorrentsInfo()
                .setHash("3333333333333333333333333333333333333333")
                .setName("[ToonsHub] 魂环 S01E01-E07")
                .setSavePath(savePath)
                .setState(TorrentsStateEnum.stoppedDL);

        assertTrue(new qBittorrent(new DownloadService()).rename(ti));
        assertEquals(2, renamed.size());
        assertEquals("[ToonsHub] 魂环 S01E04.mkv",
                renamed.get("SpiritCircle/[ToonsHub] Spirit Circle - 04 [CR][1080P][MKV].mkv"));
        assertEquals("[ToonsHub] 魂环 S01E07.mkv",
                renamed.get("SpiritCircle/[ToonsHub] Spirit Circle - 07 [CR][1080P][MKV].mkv"));
        assertEquals(Set.of(0, 1, 2, 4, 5, 7), zeroPrioIds, "existing eps 1,2,3,5,6 and NCOP must be priority=0");
        assertEquals(List.of("3333333333333333333333333333333333333333"), startedHashes);
    }

    @Test
    void partialNotDownloadStillDownloadsRemainingAndAvoidsDoubleCounting() throws Exception {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><rss version=\"2.0\"><channel>"
                + "<item><title>[Group] Demo [01][1080P]</title><enclosure url=\"magnet:?xt=urn:btih:1111111111111111111111111111111111111111\" length=\"1000\" type=\"application/x-bittorrent\"/></item>"
                + "<item><title>[Group] Demo [02][1080P]</title><enclosure url=\"magnet:?xt=urn:btih:2222222222222222222222222222222222222222\" length=\"1000\" type=\"application/x-bittorrent\"/></item>"
                + "<item><title>[Group] Demo [03][1080P]</title><enclosure url=\"magnet:?xt=urn:btih:3333333333333333333333333333333333333333\" length=\"1000\" type=\"application/x-bittorrent\"/></item>"
                + "<item><title>[Group] Demo [04][1080P]</title><enclosure url=\"magnet:?xt=urn:btih:4444444444444444444444444444444444444444\" length=\"1000\" type=\"application/x-bittorrent\"/></item>"
                + "<item><title>[Group] Demo [05][1080P]</title><enclosure url=\"magnet:?xt=urn:btih:5555555555555555555555555555555555555555\" length=\"1000\" type=\"application/x-bittorrent\"/></item>"
                + "<item><title>[Group] Demo [01-07][1080P]</title><enclosure url=\"magnet:?xt=urn:btih:7777777777777777777777777777777777777777\" length=\"7000\" type=\"application/x-bittorrent\"/></item>"
                + "<item><title>[Group] Demo [06-07][1080P]</title><enclosure url=\"magnet:?xt=urn:btih:6666666666666666666666666666666666666666\" length=\"2000\" type=\"application/x-bittorrent\"/></item>"
                + "</channel></rss>";
        byte[] payload = xml.getBytes(StandardCharsets.UTF_8);
        qbServer.createContext("/rss", ex -> {
            ex.getResponseHeaders().add("Content-Type", "application/xml; charset=UTF-8");
            reply(ex, 200, xml);
        });
        String rssUrl = "http://127.0.0.1:" + qbServer.getAddress().getPort() + "/rss";

        // Stub DOWNLOAD to capture added hashes without waiting 30s
        List<String> addedHashes = new ArrayList<>();
        Field downloadField = TorrentUtil.class.getDeclaredField("DOWNLOAD");
        downloadField.setAccessible(true);
        downloadField.set(null, new ani.rss.download.BaseDownload() {
            @Override public Boolean login(Boolean test, Config config) { return true; }
            @Override public List<TorrentsInfo> getTorrentsInfos() { return List.of(); }
            @Override public Boolean download(Ani a, Item it, String savePath, java.io.File torrentFile) {
                addedHashes.add(it.getInfoHash());
                return true;
            }
            @Override public Boolean delete(TorrentsInfo torrentsInfo, Boolean deleteFiles) { return true; }
            @Override public Boolean rename(TorrentsInfo torrentsInfo) { return true; }
            @Override public Boolean addTags(TorrentsInfo torrentsInfo, String tags) { return true; }
            @Override public void updateTrackers(Set<String> trackers) {}
            @Override public void setSavePath(TorrentsInfo torrentsInfo, String path) {}
        });

        ConfigUtil.CONFIG.setDownloadRetry(1).setNotificationConfigList(new ArrayList<>());

        // Case A: Partial notDownload=[1.0] must NOT skip 01-07; full notDownload=[6.0,7.0] MUST skip 06-07.
        // Unique master episodes across 1..5 + 01-07 = 7 unique eps (< totalEpisodeNumber=8), so enable stays true!
        Ani ani = createAni("Demo", "Group")
                .setUrl(rssUrl)
                .setEnable(true)
                .setNotDownload(List.of(1.0, 6.0, 7.0))
                .setTotalEpisodeNumber(8);
        AniUtil.ANI_LIST.add(ani);
        boolean origAutoDisabled = Boolean.TRUE.equals(ConfigUtil.CONFIG.getAutoDisabled());
        ConfigUtil.CONFIG.setAutoDisabled(true);
        try {
            new DownloadService().downloadAni(ani);
        } finally {
            ConfigUtil.CONFIG.setAutoDisabled(origAutoDisabled);
        }

        assertTrue(addedHashes.contains("7777777777777777777777777777777777777777"),
                "01-07 must still be submitted when only ep 1 is in notDownload");
        assertFalse(addedHashes.contains("6666666666666666666666666666666666666666"),
                "06-07 must be skipped when ALL covered episodes (6,7) are in notDownload");
        assertTrue(ani.getEnable(),
                "1..5 + 01-07 cover only 7 unique episodes, must NOT prematurely disable totalEpisodeNumber=8");
    }
}
