package ani.rss.service;

import com.dampcake.bencode.Bencode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class TrackerScrapeServiceTest {
    private HttpServer httpServer;
    private DatagramSocket udpServer;
    private volatile boolean running;

    @AfterEach
    void tearDown() {
        running = false;
        if (httpServer != null) httpServer.stop(0);
        if (udpServer != null) udpServer.close();
    }

    private String startMockUdpTracker(Map<String, int[]> stats, AtomicInteger scrapeHits) throws Exception {
        udpServer = new DatagramSocket(0, java.net.InetAddress.getByName("127.0.0.1"));
        running = true;
        int port = udpServer.getLocalPort();
        Thread t = new Thread(() -> {
            byte[] buf = new byte[2048];
            while (running) {
                try {
                    DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                    udpServer.receive(pkt);
                    ByteBuffer in = ByteBuffer.wrap(pkt.getData(), 0, pkt.getLength());
                    long first = in.getLong();
                    int action = in.getInt();
                    int tx = in.getInt();
                    if (action == 0 && first == 0x41727101980L) {
                        byte[] resp = ByteBuffer.allocate(16)
                                .putInt(0).putInt(tx).putLong(0x123456789ABCDEF0L).array();
                        udpServer.send(new DatagramPacket(resp, resp.length, pkt.getAddress(), pkt.getPort()));
                    } else if (action == 2) {
                        scrapeHits.incrementAndGet();
                        int count = in.remaining() / 20;
                        ByteBuffer out = ByteBuffer.allocate(8 + count * 12).putInt(2).putInt(tx);
                        for (int i = 0; i < count; i++) {
                            byte[] rawHash = new byte[20];
                            in.get(rawHash);
                            String hex = HexFormat.of().formatHex(rawHash);
                            int[] s = stats.getOrDefault(hex, new int[]{0, 0, 0});
                            out.putInt(s[0]).putInt(s[1]).putInt(s[2]);
                        }
                        byte[] resp = out.array();
                        udpServer.send(new DatagramPacket(resp, resp.length, pkt.getAddress(), pkt.getPort()));
                    }
                } catch (Exception ignored) {
                    if (!running) break;
                }
            }
        });
        t.setDaemon(true);
        t.start();
        return "udp://127.0.0.1:" + port + "/announce";
    }

    private String startMockHttpTracker(Map<String, int[]> stats, AtomicInteger scrapeHits) throws Exception {
        httpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        httpServer.createContext("/scrape", ex -> {
            scrapeHits.incrementAndGet();
            Map<String, Object> files = new LinkedHashMap<>();
            stats.forEach((hex, s) -> {
                String rawKey = new String(HexFormat.of().parseHex(hex), StandardCharsets.ISO_8859_1);
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("complete", s[0]);
                entry.put("downloaded", s[1]);
                entry.put("incomplete", s[2]);
                files.put(rawKey, entry);
            });
            byte[] encoded = new Bencode(StandardCharsets.ISO_8859_1).encode(Map.of("files", files));
            ex.sendResponseHeaders(200, encoded.length);
            ex.getResponseBody().write(encoded);
            ex.close();
        });
        httpServer.start();
        return "http://127.0.0.1:" + httpServer.getAddress().getPort() + "/scrape";
    }

    @Test
    void udpAndHttpTrackersAggregateMaxAndCacheResults() throws Exception {
        java.lang.reflect.Field versionField = ani.rss.commons.MavenUtils.class.getDeclaredField("version");
        versionField.setAccessible(true);
        versionField.set(null, "3.3.3");

        String h1 = "54cd3de3dad6681413ce77f8ebe0a1993cff5bee";
        String h2 = "6f2ded4cc05f6323261b0ca354afcb4c300f9777";
        AtomicInteger udpHits = new AtomicInteger();
        AtomicInteger httpHits = new AtomicInteger();

        String udpUrl = startMockUdpTracker(Map.of(
                h1, new int[]{84, 287, 65},
                h2, new int[]{93, 237, 104}
        ), udpHits);
        String httpUrl = startMockHttpTracker(Map.of(
                h1, new int[]{141, 485, 8},
                h2, new int[]{121, 409, 9}
        ), httpHits);

        TrackerScrapeService service = new TrackerScrapeService(List.of(
                httpUrl,
                udpUrl,
                "udp://127.0.0.1:1/announce" // unreachable tracker must not fail scrape
        ));

        Map<String, TrackerScrapeService.SwarmCount> first = service.scrape(List.of(h1, h2, h1.toUpperCase(), "invalid"));
        assertEquals(2, first.size());
        assertEquals(141, first.get(h1).getSeeders(), "max(84, 141) = 141");
        assertEquals(65, first.get(h1).getLeechers(), "max(65, 8) = 65");
        assertEquals(121, first.get(h2).getSeeders());
        assertEquals(104, first.get(h2).getLeechers());
        assertEquals(1, udpHits.get());
        assertEquals(1, httpHits.get());

        // Second call must hit cache (0 additional network requests).
        Map<String, TrackerScrapeService.SwarmCount> second = service.scrape(List.of(h1, h2));
        assertEquals(141, second.get(h1).getSeeders());
        assertEquals(1, udpHits.get());
        assertEquals(1, httpHits.get());
    }
}
