package ani.rss.util.other;

import ani.rss.config.DefaultAniFactory;
import ani.rss.entity.Ani;
import ani.rss.entity.Item;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SwarmCountTest {
    @Test
    void acceptsNonNegativeCounts() {
        assertEquals(0, ItemsUtil.parseSwarmCount("0"));
        assertEquals(12, ItemsUtil.parseSwarmCount(" 12 "));
    }

    @Test
    void unknownIsNotZero() {
        assertNull(ItemsUtil.parseSwarmCount(null));
        assertNull(ItemsUtil.parseSwarmCount(""));
        assertNull(ItemsUtil.parseSwarmCount("-1"));
        assertNull(ItemsUtil.parseSwarmCount("unknown"));
        assertNull(ItemsUtil.parseSwarmCount("999999999999999999"));
    }

    @Test
    void parsesNyaaRssSwarmCountsEndToEnd() throws Exception {
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <rss version="2.0" xmlns:nyaa="https://nyaa.si/xmlns/nyaa">
                  <channel>
                    <title>Nyaa Mock</title>
                    <item>
                      <title>[TestGroup] Sample Anime - 04 [1080p]</title>
                      <link>https://nyaa.si/download/4.torrent</link>
                      <nyaa:infoHash>0000000000000000000000000000000000000004</nyaa:infoHash>
                      <nyaa:size>276.8 MiB</nyaa:size>
                      <nyaa:seeders>invalid</nyaa:seeders>
                      <nyaa:leechers>-3</nyaa:leechers>
                    </item>
                    <item>
                      <title>[TestGroup] Sample Anime - 03 [1080p]</title>
                      <link>https://nyaa.si/download/3.torrent</link>
                      <nyaa:infoHash>0000000000000000000000000000000000000003</nyaa:infoHash>
                      <nyaa:size>250.0 MiB</nyaa:size>
                    </item>
                    <item>
                      <title>[TestGroup] Sample Anime - 02 [1080p]</title>
                      <link>https://nyaa.si/download/2.torrent</link>
                      <nyaa:infoHash>0000000000000000000000000000000000000002</nyaa:infoHash>
                      <nyaa:size>260.0 MiB</nyaa:size>
                      <nyaa:seeders>0</nyaa:seeders>
                      <nyaa:leechers>2</nyaa:leechers>
                    </item>
                    <item>
                      <title>[TestGroup] Sample Anime - 01 [1080p]</title>
                      <link>https://nyaa.si/download/1.torrent</link>
                      <nyaa:infoHash>0000000000000000000000000000000000000001</nyaa:infoHash>
                      <nyaa:size>280.0 MiB</nyaa:size>
                      <nyaa:seeders>95</nyaa:seeders>
                      <nyaa:leechers>60</nyaa:leechers>
                    </item>
                  </channel>
                </rss>
                """;
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            byte[] payload = xml.getBytes(StandardCharsets.UTF_8);
            server.createContext("/rss", exchange -> {
                exchange.getResponseHeaders().add("Content-Type", "application/xml; charset=UTF-8");
                exchange.sendResponseHeaders(200, payload.length);
                exchange.getResponseBody().write(payload);
                exchange.close();
            });
            server.start();

            // MavenUtils checks cached version before SpringUtil; avoid booting Spring for RSS test.
            var versionField = ani.rss.commons.MavenUtils.class.getDeclaredField("version");
            versionField.setAccessible(true);
            versionField.set(null, "3.3.3");

            Ani ani = DefaultAniFactory.create()
                    .setTitle("Sample Anime")
                    .setBgmUrl("https://bgm.tv/subject/12345")
                    .setSeason(1)
                    .setOva(false)
                    .setExclude(List.of())
                    .setMatch(List.of())
                    .setGlobalExclude(false);

            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/rss";
            List<Item> items = ItemsUtil.getItems(ani, url, "TestGroup");
            assertEquals(4, items.size());

            Item ep1 = items.stream().filter(i -> i.getEpisode() == 1.0).findFirst().orElseThrow();
            assertEquals(95, ep1.getSeeders());
            assertEquals(60, ep1.getLeechers());

            Item ep2 = items.stream().filter(i -> i.getEpisode() == 2.0).findFirst().orElseThrow();
            assertEquals(0, ep2.getSeeders());
            assertEquals(2, ep2.getLeechers());

            Item ep3 = items.stream().filter(i -> i.getEpisode() == 3.0).findFirst().orElseThrow();
            assertNull(ep3.getSeeders());
            assertNull(ep3.getLeechers());

            Item ep4 = items.stream().filter(i -> i.getEpisode() == 4.0).findFirst().orElseThrow();
            assertNull(ep4.getSeeders());
            assertNull(ep4.getLeechers());
        } finally {
            server.stop(0);
        }
    }
}
