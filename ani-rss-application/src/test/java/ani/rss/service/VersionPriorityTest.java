package ani.rss.service;

import ani.rss.commons.MavenUtils;
import ani.rss.config.DefaultAniFactory;
import ani.rss.download.BaseDownload;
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
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class VersionPriorityTest {
    @TempDir
    Path tempDir;

    private Object originalDownload;
    private String originalConfigProp;
    private Boolean originalDelete;
    private Boolean originalStandbyRss;
    private Boolean originalCoexist;
    private Boolean originalFileExist;
    private Integer originalDownloadRetry;
    private String originalDownloadPathTemplate;
    private HttpServer server;

    private final List<TorrentsInfo> liveTorrents = new ArrayList<>();
    private final List<String> deletedHashes = new ArrayList<>();
    private final AtomicBoolean acceptAdd = new AtomicBoolean(true);

    @BeforeEach
    void setUp() throws Exception {
        originalConfigProp = System.getProperty("CONFIG");
        System.setProperty("CONFIG", tempDir.toString());

        Field versionField = MavenUtils.class.getDeclaredField("version");
        versionField.setAccessible(true);
        versionField.set(null, "3.3.3");

        Config c = ConfigUtil.CONFIG;
        originalDelete = c.getDelete();
        originalStandbyRss = c.getStandbyRss();
        originalCoexist = c.getCoexist();
        originalFileExist = c.getFileExist();
        originalDownloadRetry = c.getDownloadRetry();
        originalDownloadPathTemplate = c.getDownloadPathTemplate();

        c.setDelete(true)
                .setStandbyRss(true)
                .setCoexist(false)
                .setFileExist(false)
                .setDownloadRetry(1)
                .setDownloadPathTemplate(tempDir.resolve("media").toString())
                .setNotificationConfigList(new ArrayList<>());

        Field downloadField = TorrentUtil.class.getDeclaredField("DOWNLOAD");
        downloadField.setAccessible(true);
        originalDownload = downloadField.get(null);
        downloadField.set(null, stubDownload());

        var ctx = new org.springframework.context.support.StaticApplicationContext();
        ctx.registerSingleton("downloadService", DownloadService.class);
        ctx.registerSingleton("clearService", ClearService.class);
        ctx.refresh();
        new cn.hutool.extra.spring.SpringUtil().setApplicationContext(ctx);

        liveTorrents.clear();
        deletedHashes.clear();
        acceptAdd.set(true);
        AniUtil.ANI_LIST.clear();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (server != null) server.stop(0);
        AniUtil.ANI_LIST.clear();

        Field downloadField = TorrentUtil.class.getDeclaredField("DOWNLOAD");
        downloadField.setAccessible(true);
        downloadField.set(null, originalDownload);

        Config c = ConfigUtil.CONFIG;
        c.setDelete(originalDelete)
                .setStandbyRss(originalStandbyRss)
                .setCoexist(originalCoexist)
                .setFileExist(originalFileExist)
                .setDownloadRetry(originalDownloadRetry)
                .setDownloadPathTemplate(originalDownloadPathTemplate);

        if (originalConfigProp == null) System.clearProperty("CONFIG");
        else System.setProperty("CONFIG", originalConfigProp);
    }

    private BaseDownload stubDownload() {
        return new BaseDownload() {
            @Override public Boolean login(Boolean test, Config config) { return true; }
            @Override public List<TorrentsInfo> getTorrentsInfos() { return new ArrayList<>(liveTorrents); }
            @Override public Boolean download(Ani ani, Item item, String savePath, File torrentFile) {
                if (!acceptAdd.get()) return false;
                liveTorrents.add(new TorrentsInfo()
                        .setHash(item.getInfoHash())
                        .setName(item.getReName())
                        .setSavePath(savePath)
                        .setState(TorrentsStateEnum.downloading)
                        .setTagList(List.of("ani-rss")));
                return true;
            }
            @Override public Boolean delete(TorrentsInfo torrentsInfo, Boolean deleteFiles) {
                deletedHashes.add(torrentsInfo.getHash());
                liveTorrents.removeIf(t -> t.getHash().equalsIgnoreCase(torrentsInfo.getHash()));
                return true;
            }
            @Override public Boolean rename(TorrentsInfo torrentsInfo) { return true; }
            @Override public Boolean addTags(TorrentsInfo torrentsInfo, String tags) { return true; }
            @Override public void updateTrackers(Set<String> trackers) {}
            @Override public void setSavePath(TorrentsInfo torrentsInfo, String path) {}
        };
    }

    private String startRss(String... items) throws Exception {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><rss version=\"2.0\"><channel>"
                + String.join("", items) + "</channel></rss>";
        byte[] payload = xml.getBytes(StandardCharsets.UTF_8);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/rss", ex -> {
            ex.getResponseHeaders().add("Content-Type", "application/xml; charset=UTF-8");
            ex.sendResponseHeaders(200, payload.length);
            ex.getResponseBody().write(payload);
            ex.close();
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/rss";
    }

    private static String itemXml(String title, String hash) {
        return "<item><title>" + title + "</title>"
                + "<enclosure url=\"magnet:?xt=urn:btih:" + hash + "\" length=\"1000\" type=\"application/x-bittorrent\"/></item>";
    }

    private Ani createAni(String rssUrl) {
        return DefaultAniFactory.create()
                .setId("ver-demo")
                .setTitle("Demo")
                .setBgmUrl("https://bgm.tv/subject/12345")
                .setUrl(rssUrl)
                .setSeason(1)
                .setEnable(true)
                .setOva(false)
                .setExclude(List.of())
                .setMatch(List.of())
                .setGlobalExclude(false);
    }

    @Test
    void extractsAttachedAndStandaloneVersions() {
        assertEquals(1, RenameUtil.extractVersion("[01]", "[Group] Anime [01][1080P]"));
        assertEquals(2, RenameUtil.extractVersion("[01v2]", "[Group] Anime [01v2][1080P]"));
        assertEquals(3, RenameUtil.extractVersion("[01V3]", "[Group] Anime [01V3][1080P]"));
        assertEquals(10, RenameUtil.extractVersion("[01v10]", "[Group] Anime [01v10][1080P]"));
        assertEquals(2, RenameUtil.extractVersion(" - 01v2", "[LoliHouse] 22/7 / Nanabun no Nijuuni - 01v2 [WebRip 1080p HEVC-10bit AAC][英文内封字幕]"));
        assertEquals(2, RenameUtil.extractVersion(" - 06", "[ANi] 擅長逃跑的殿下 - 06 [1080P][Baha][WEB-DL][AAC AVC][CHT][V2]"));
        assertEquals(2, RenameUtil.extractVersion(" - 03", "[Prejudice-Studio] Demo - 03 [WebRip 1080p][V2]"));
        assertEquals(2, RenameUtil.extractVersion("[01]", "[Group] Anime [01][V2][1080P]"));

        // Verify full RenameUtil.rename captures dash-prefixed - 01v2 / - 01v3 end-to-end
        Ani ani = createAni("http://127.0.0.1/rss");
        Item dashV2 = new Item().setTitle("[LoliHouse] 22/7 / Nanabun no Nijuuni - 01v2 [WebRip 1080p HEVC-10bit AAC][英文内封字幕]").setSubgroup("LoliHouse");
        assertTrue(RenameUtil.rename(ani, dashV2));
        assertEquals(1.0, dashV2.getEpisode());
        assertEquals(2, dashV2.getVersion());

        Item dashV3 = new Item().setTitle("[喵萌奶茶屋&LoliHouse] 白猫计划 零之纪元 / Shironeko Project Zero Chronicle - 01v3 [WebRip 1080p HEVC-10bit AAC][简繁内封字幕]").setSubgroup("LoliHouse");
        assertTrue(RenameUtil.rename(ani, dashV3));
        assertEquals(1.0, dashV3.getEpisode());
        assertEquals(3, dashV3.getVersion());
    }

    @Test
    void deduplicationPrefersHigherVersionRegardlessOfRssOrder() throws Exception {
        String h1 = "1111111111111111111111111111111111111111";
        String h2 = "2222222222222222222222222222222222222222";
        String h10 = "3333333333333333333333333333333333333333";

        // v1 listed FIRST (top of RSS), v2 listed second: v2 MUST still win.
        String rss1 = startRss(
                itemXml("[Group] Demo [01][1080P]", h1),
                itemXml("[Group] Demo [01v2][1080P]", h2)
        );
        List<Item> res1 = ItemsUtil.getItems(createAni(rss1), rss1, "Group");
        assertEquals(1, res1.size());
        assertEquals(h2, res1.get(0).getInfoHash());
        assertEquals(2, res1.get(0).getVersion());
        server.stop(0);

        // Standalone [V2] vs v1 and [01v10] vs [01v2].
        String rss2 = startRss(
                itemXml("[ANi] Demo - 06 [1080P][Baha]", h1),
                itemXml("[ANi] Demo - 06 [1080P][Baha][V2]", h2),
                itemXml("[Group] Demo [02v2][1080P]", h2),
                itemXml("[Group] Demo [02v10][1080P]", h10)
        );
        List<Item> res2 = ItemsUtil.getItems(createAni(rss2), rss2, "Group");
        assertEquals(2, res2.size());
        assertEquals(2, res2.stream().filter(i -> i.getEpisode() == 6.0).findFirst().orElseThrow().getVersion());
        assertEquals(10, res2.stream().filter(i -> i.getEpisode() == 2.0).findFirst().orElseThrow().getVersion());
    }

    @Test
    void failedV2AddPreservesExistingV1TorrentAndFile() throws Exception {
        String v1Hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
        String v2Hash = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
        String rssUrl = startRss(itemXml("[Group] Demo [01v2][1080P]", v2Hash));
        Ani ani = createAni(rssUrl);
        AniUtil.ANI_LIST.add(ani);

        DownloadService ds = new DownloadService();
        String savePath = ds.getDownloadPath(ani);
        Files.createDirectories(Path.of(savePath));
        Path oldFile = Path.of(savePath, "[Group] Demo S01E01.mkv");
        Files.writeString(oldFile, "v1-video");

        liveTorrents.add(new TorrentsInfo()
                .setHash(v1Hash)
                .setName("[Group] Demo S01E01")
                .setSavePath(savePath)
                .setState(TorrentsStateEnum.stalledUP)
                .setTagList(List.of("ani-rss")));

        acceptAdd.set(false);
        ds.downloadAni(ani);

        assertTrue(deletedHashes.isEmpty(), "existing v1 torrent must not be deleted when v2 add fails");
        assertTrue(Files.exists(oldFile), "existing v1 video file must be preserved when v2 add fails");
    }

    @Test
    void successfulV2AddDeletesOldV1AndKeepsNewV2() throws Exception {
        String v1Hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
        String v2Hash = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
        String rssUrl = startRss(itemXml("[Group] Demo [01v2][1080P]", v2Hash));
        Ani ani = createAni(rssUrl);
        AniUtil.ANI_LIST.add(ani);

        DownloadService ds = new DownloadService();
        String savePath = ds.getDownloadPath(ani);
        Files.createDirectories(Path.of(savePath));

        liveTorrents.add(new TorrentsInfo()
                .setHash(v1Hash)
                .setName("[Group] Demo S01E01")
                .setSavePath(savePath)
                .setState(TorrentsStateEnum.stalledUP)
                .setTagList(List.of("ani-rss")));

        acceptAdd.set(true);
        ds.downloadAni(ani);

        assertEquals(List.of(v1Hash), deletedHashes, "must delete only old v1 hash, never the new v2 hash");
        assertEquals(1, liveTorrents.size());
        assertEquals(v2Hash, liveTorrents.get(0).getHash());
    }

    @Test
    void fileExistAllowsV2WashOnlyWhenAutoDeleteEnabled() throws Exception {
        String v1Hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
        String v2Hash = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
        String rssUrl = startRss(itemXml("[SweetSub&amp;LoliHouse] Demo - 01v2 [WebRip 1080p]", v2Hash));
        Ani ani = createAni(rssUrl);
        AniUtil.ANI_LIST.add(ani);

        ConfigUtil.CONFIG.setFileExist(true).setRename(true).setDelete(false).setStandbyRss(true).setCoexist(false);
        DownloadService ds = new DownloadService();
        String savePath = ds.getDownloadPath(ani);
        Files.createDirectories(Path.of(savePath));
        Files.writeString(Path.of(savePath, "[Group] Demo S01E01.mkv"), "v1-video");

        liveTorrents.add(new TorrentsInfo()
                .setHash(v1Hash)
                .setName("[Group] Demo S01E01")
                .setSavePath(savePath)
                .setState(TorrentsStateEnum.stalledUP)
                .setTagList(List.of("ani-rss")));

        // delete=false: v2 must be skipped safely without duplicating v1
        acceptAdd.set(true);
        ds.downloadAni(ani);
        assertEquals(1, liveTorrents.size());
        assertEquals(v1Hash, liveTorrents.get(0).getHash());
        assertTrue(deletedHashes.isEmpty());

        // Clear saved torrent record created by itemDownloaded skip so we can test delete=true cleanly
        File torrentDir = new File(TorrentUtil.getTorrent(ani, new Item().setInfoHash(v2Hash)).getParent());
        if (torrentDir.exists()) {
            Files.walk(torrentDir.toPath()).sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }

        // delete=true + standbyRss=true + coexist=false: v2 washes v1 and deletes old hash
        ConfigUtil.CONFIG.setDelete(true);
        ds.downloadAni(ani);
        assertEquals(List.of(v1Hash), deletedHashes, "fileExist=true + delete=true must wash old v1");
        assertEquals(1, liveTorrents.size());
        assertEquals(v2Hash, liveTorrents.get(0).getHash());
    }
}
