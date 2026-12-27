package ani.rss.service;

import ani.rss.commons.MavenUtils;
import ani.rss.config.DefaultAniFactory;
import ani.rss.download.BaseDownload;
import ani.rss.entity.Ani;
import ani.rss.entity.Config;
import ani.rss.entity.Item;
import ani.rss.entity.torrent.TorrentsInfo;
import ani.rss.util.other.AniUtil;
import ani.rss.util.other.ConfigUtil;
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
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class DownloadFailureCountTest {
    @TempDir
    Path tempDir;

    private Object originalDownload;
    private String originalConfigProp;
    private Boolean originalAutoDisabled;
    private Integer originalDownloadRetry;
    private Integer originalDownloadCount;
    private Boolean originalFileExist;
    private Boolean originalStandbyRss;
    private Boolean originalDelete;
    private String originalDownloadPathTemplate;
    private HttpServer server;

    private final List<String> submittedHashes = new ArrayList<>();
    private final AtomicInteger failRemaining = new AtomicInteger(0);

    @BeforeEach
    void setUp() throws Exception {
        originalConfigProp = System.getProperty("CONFIG");
        System.setProperty("CONFIG", tempDir.toString());

        Field versionField = MavenUtils.class.getDeclaredField("version");
        versionField.setAccessible(true);
        versionField.set(null, "3.3.3");

        Config config = ConfigUtil.CONFIG;
        originalAutoDisabled = config.getAutoDisabled();
        originalDownloadRetry = config.getDownloadRetry();
        originalDownloadCount = config.getDownloadCount();
        originalFileExist = config.getFileExist();
        originalStandbyRss = config.getStandbyRss();
        originalDelete = config.getDelete();
        originalDownloadPathTemplate = config.getDownloadPathTemplate();

        config.setAutoDisabled(true)
                .setDownloadRetry(2)
                .setDownloadCount(0)
                .setFileExist(false)
                .setStandbyRss(false)
                .setDelete(false)
                .setDownloadPathTemplate(tempDir.resolve("media").toString())
                .setNotificationConfigList(new ArrayList<>());

        Field downloadField = TorrentUtil.class.getDeclaredField("DOWNLOAD");
        downloadField.setAccessible(true);
        originalDownload = downloadField.get(null);
        downloadField.set(null, stubDownload());

        submittedHashes.clear();
        failRemaining.set(0);
        AniUtil.ANI_LIST.clear();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (server != null) {
            server.stop(0);
        }
        AniUtil.ANI_LIST.clear();

        Field downloadField = TorrentUtil.class.getDeclaredField("DOWNLOAD");
        downloadField.setAccessible(true);
        downloadField.set(null, originalDownload);

        Config config = ConfigUtil.CONFIG;
        config.setAutoDisabled(originalAutoDisabled)
                .setDownloadRetry(originalDownloadRetry)
                .setDownloadCount(originalDownloadCount)
                .setFileExist(originalFileExist)
                .setStandbyRss(originalStandbyRss)
                .setDelete(originalDelete)
                .setDownloadPathTemplate(originalDownloadPathTemplate);

        if (originalConfigProp == null) {
            System.clearProperty("CONFIG");
        } else {
            System.setProperty("CONFIG", originalConfigProp);
        }
    }

    private BaseDownload stubDownload() {
        return new BaseDownload() {
            @Override
            public Boolean login(Boolean test, Config config) {
                return true;
            }

            @Override
            public List<TorrentsInfo> getTorrentsInfos() {
                return List.of();
            }

            @Override
            public Boolean download(Ani ani, Item item, String savePath, File torrentFile) {
                submittedHashes.add(item.getInfoHash());
                if (failRemaining.getAndDecrement() > 0) {
                    return false;
                }
                return true;
            }

            @Override
            public Boolean delete(TorrentsInfo torrentsInfo, Boolean deleteFiles) {
                return true;
            }

            @Override
            public Boolean rename(TorrentsInfo torrentsInfo) {
                return true;
            }

            @Override
            public Boolean addTags(TorrentsInfo torrentsInfo, String tags) {
                return true;
            }

            @Override
            public void updateTrackers(Set<String> trackers) {
            }

            @Override
            public void setSavePath(TorrentsInfo torrentsInfo, String path) {
            }
        };
    }

    private String startRss(String... itemsXml) throws Exception {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><rss version=\"2.0\"><channel>"
                + String.join("", itemsXml) + "</channel></rss>";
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

    private static String rssItem(int ep, String hash) {
        return "<item><title>[Test] Demo - " + String.format("%02d", ep) + " [1080p]</title>"
                + "<enclosure url=\"magnet:?xt=urn:btih:" + hash + "\" length=\"1000\" type=\"application/x-bittorrent\"/></item>";
    }

    private Ani createAni(String rssUrl, int totalEpisodes) {
        return DefaultAniFactory.create()
                .setId("demo-id")
                .setTitle("Demo")
                .setBgmUrl("https://bgm.tv/subject/12345")
                .setUrl(rssUrl)
                .setSeason(1)
                .setTotalEpisodeNumber(totalEpisodes)
                .setEnable(true)
                .setOva(false)
                .setExclude(List.of())
                .setMatch(List.of())
                .setGlobalExclude(false);
    }

    @Test
    void failedFinalEpisodeDoesNotDisableSubscriptionAndDeletesRecord() throws Exception {
        String hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
        String rssUrl = startRss(rssItem(1, hash));
        Ani ani = createAni(rssUrl, 1);
        AniUtil.ANI_LIST.add(ani);
        failRemaining.set(2);

        new DownloadService().downloadAni(ani);

        assertEquals(List.of(hash, hash), submittedHashes);
        assertTrue(ani.getEnable(), "failed final episode must not auto-disable subscription");
        Item item = new Item().setInfoHash(hash).setTorrent("magnet:?xt=urn:btih:" + hash);
        assertFalse(TorrentUtil.getTorrent(ani, item).exists(), "failed torrent record should be deleted");
    }

    @Test
    void successfulFinalEpisodeDisablesSubscription() throws Exception {
        String hash = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
        String rssUrl = startRss(rssItem(1, hash));
        Ani ani = createAni(rssUrl, 1);
        AniUtil.ANI_LIST.add(ani);

        new DownloadService().downloadAni(ani);

        assertEquals(List.of(hash), submittedHashes);
        assertFalse(ani.getEnable(), "confirmed final episode should auto-disable subscription");
    }

    @Test
    void failedAddStillCountsConservativelyAgainstConcurrentLimit() throws Exception {
        String h1 = "1111111111111111111111111111111111111111";
        String h2 = "2222222222222222222222222222222222222222";
        String rssUrl = startRss(rssItem(2, h2), rssItem(1, h1));
        Ani ani = createAni(rssUrl, 2);
        AniUtil.ANI_LIST.add(ani);
        ConfigUtil.CONFIG.setDownloadCount(1);
        failRemaining.set(2);

        new DownloadService().downloadAni(ani);

        assertEquals(List.of(h1, h1), submittedHashes, "second episode must not bypass downloadCount=1 after unconfirmed add");
        assertTrue(ani.getEnable());
    }
}
