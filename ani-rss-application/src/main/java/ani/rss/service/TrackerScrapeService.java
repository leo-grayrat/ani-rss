package ani.rss.service;

import ani.rss.util.basic.HttpReq;
import cn.hutool.core.util.StrUtil;
import com.dampcake.bencode.Bencode;
import com.dampcake.bencode.Type;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.net.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

@Slf4j
@Service
public class TrackerScrapeService {
    private static final long UDP_PROTOCOL_ID = 0x41727101980L;
    private static final int UDP_BATCH_SIZE = 74;
    private static final int HTTP_BATCH_SIZE = 40;
    private static final int UDP_TIMEOUT_MS = 2500;
    private static final long CACHE_TTL_MS = TimeUnit.MINUTES.toMillis(10);

    public static final List<String> DEFAULT_TRACKERS = List.of(
            "https://tracker.anibt.net/scrape",
            "udp://tracker.opentrackr.org:1337/announce",
            "udp://tracker.dler.org:6969/announce"
    );

    private final List<String> trackers;
    private final Map<String, CacheEntry> cache = new ConcurrentHashMap<>();

    public TrackerScrapeService() {
        this(DEFAULT_TRACKERS);
    }

    public TrackerScrapeService(List<String> trackers) {
        this.trackers = List.copyOf(trackers);
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SwarmCount {
        private int seeders;
        private int leechers;
    }

    private record CacheEntry(SwarmCount count, long expiresAt) {
    }

    public Map<String, SwarmCount> scrape(List<String> rawHashes) {
        if (rawHashes == null || rawHashes.isEmpty()) {
            return Map.of();
        }
        long now = System.currentTimeMillis();
        Map<String, SwarmCount> result = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        for (String h : rawHashes) {
            if (StrUtil.isBlank(h)) {
                continue;
            }
            String norm = h.trim().toLowerCase(Locale.ROOT);
            if (!isHex40(norm) || !seen.add(norm)) {
                continue;
            }
            CacheEntry entry = cache.get(norm);
            if (entry != null && entry.expiresAt() > now) {
                result.put(norm, entry.count());
            } else {
                missing.add(norm);
            }
        }

        if (missing.isEmpty() || trackers.isEmpty()) {
            return result;
        }

        Map<String, SwarmCount> merged = new ConcurrentHashMap<>();
        List<CompletableFuture<Void>> futures = new ArrayList<>();
        for (String tracker : trackers) {
            futures.add(CompletableFuture.runAsync(() -> {
                Map<String, SwarmCount> partial = tracker.startsWith("udp://")
                        ? scrapeUdp(tracker, missing)
                        : scrapeHttp(tracker, missing);
                partial.forEach((hash, count) -> merged.merge(hash, count,
                        (a, b) -> new SwarmCount(
                                Math.max(a.getSeeders(), b.getSeeders()),
                                Math.max(a.getLeechers(), b.getLeechers())
                        )));
            }));
        }

        try {
            CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]))
                    .get(4, TimeUnit.SECONDS);
        } catch (TimeoutException ignored) {
            // Keep results from trackers that already responded.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            log.debug("tracker scrape partial failure: {}", e.getMessage());
        }

        long expiresAt = System.currentTimeMillis() + CACHE_TTL_MS;
        merged.forEach((hash, count) -> {
            cache.put(hash, new CacheEntry(count, expiresAt));
            result.put(hash, count);
        });
        return result;
    }

    private Map<String, SwarmCount> scrapeUdp(String trackerUrl, List<String> hashes) {
        Map<String, SwarmCount> out = new HashMap<>();
        URI uri;
        try {
            uri = URI.create(trackerUrl);
        } catch (IllegalArgumentException e) {
            return out;
        }
        String host = uri.getHost();
        int port = uri.getPort();
        if (StrUtil.isBlank(host) || port <= 0) {
            return out;
        }
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setSoTimeout(UDP_TIMEOUT_MS);
            InetAddress addr = InetAddress.getByName(host);

            int txConnect = ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE);
            ByteBuffer connectReq = ByteBuffer.allocate(16)
                    .putLong(UDP_PROTOCOL_ID)
                    .putInt(0)
                    .putInt(txConnect);
            byte[] cBytes = connectReq.array();
            socket.send(new DatagramPacket(cBytes, cBytes.length, addr, port));

            byte[] cRespBuf = new byte[16];
            DatagramPacket cResp = new DatagramPacket(cRespBuf, cRespBuf.length);
            socket.receive(cResp);
            if (cResp.getLength() < 16) {
                return out;
            }
            ByteBuffer cb = ByteBuffer.wrap(cRespBuf, 0, 16);
            int action = cb.getInt();
            int rtx = cb.getInt();
            long connId = cb.getLong();
            if (action != 0 || rtx != txConnect) {
                return out;
            }

            for (int start = 0; start < hashes.size(); start += UDP_BATCH_SIZE) {
                List<String> batch = hashes.subList(start, Math.min(start + UDP_BATCH_SIZE, hashes.size()));
                int txScrape = ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE);
                ByteBuffer sReq = ByteBuffer.allocate(16 + batch.size() * 20)
                        .putLong(connId)
                        .putInt(2)
                        .putInt(txScrape);
                for (String hex : batch) {
                    sReq.put(hexToBytes(hex));
                }
                byte[] sBytes = sReq.array();
                socket.send(new DatagramPacket(sBytes, sBytes.length, addr, port));

                byte[] sRespBuf = new byte[8 + batch.size() * 12];
                DatagramPacket sResp = new DatagramPacket(sRespBuf, sRespBuf.length);
                socket.receive(sResp);
                if (sResp.getLength() < 8) {
                    continue;
                }
                ByteBuffer sb = ByteBuffer.wrap(sRespBuf, 0, sResp.getLength());
                int sAct = sb.getInt();
                int sRtx = sb.getInt();
                if (sAct != 2 || sRtx != txScrape) {
                    continue;
                }
                for (int i = 0; i < batch.size() && sb.remaining() >= 12; i++) {
                    int seeders = sb.getInt();
                    sb.getInt(); // completed
                    int leechers = sb.getInt();
                    out.put(batch.get(i), new SwarmCount(seeders, leechers));
                }
            }
        } catch (Exception e) {
            log.debug("udp scrape {} failed: {}", trackerUrl, e.getMessage());
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private Map<String, SwarmCount> scrapeHttp(String trackerUrl, List<String> hashes) {
        Map<String, SwarmCount> out = new HashMap<>();
        String scrapeUrl = trackerUrl.endsWith("/announce")
                ? trackerUrl.substring(0, trackerUrl.length() - "/announce".length()) + "/scrape"
                : trackerUrl;
        Bencode bencode = new Bencode(StandardCharsets.ISO_8859_1);

        for (int start = 0; start < hashes.size(); start += HTTP_BATCH_SIZE) {
            List<String> batch = hashes.subList(start, Math.min(start + HTTP_BATCH_SIZE, hashes.size()));
            StringBuilder qs = new StringBuilder();
            for (int i = 0; i < batch.size(); i++) {
                if (i > 0) qs.append('&');
                qs.append("info_hash=").append(percentEncodeRaw(hexToBytes(batch.get(i))));
            }
            String fullUrl = scrapeUrl + (scrapeUrl.contains("?") ? "&" : "?") + qs;
            try {
                byte[] body = HttpReq.get(fullUrl).timeout(3000).thenFunction(res -> {
                    if (!res.isOk()) {
                        return null;
                    }
                    return res.bodyBytes();
                });
                if (body == null || body.length == 0) {
                    continue;
                }
                Map<String, Object> root = bencode.decode(body, Type.DICTIONARY);
                Object filesObj = root.get("files");
                if (!(filesObj instanceof Map<?, ?> files)) {
                    continue;
                }
                for (Map.Entry<?, ?> entry : files.entrySet()) {
                    if (!(entry.getKey() instanceof String rawKey) || !(entry.getValue() instanceof Map<?, ?> stats)) {
                        continue;
                    }
                    byte[] keyBytes = rawKey.getBytes(StandardCharsets.ISO_8859_1);
                    if (keyBytes.length != 20) {
                        continue;
                    }
                    String hex = bytesToHex(keyBytes);
                    int seeders = toInt(stats.get("complete"));
                    int leechers = toInt(stats.get("incomplete"));
                    out.put(hex, new SwarmCount(seeders, leechers));
                }
            } catch (Exception e) {
                log.debug("http scrape {} failed: {}", scrapeUrl, e.getMessage());
            }
        }
        return out;
    }

    private static int toInt(Object val) {
        return val instanceof Number n ? Math.max(0, n.intValue()) : 0;
    }

    private static boolean isHex40(String s) {
        if (s.length() != 40) return false;
        for (int i = 0; i < 40; i++) {
            char c = s.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
            if (!hex) return false;
        }
        return true;
    }

    private static byte[] hexToBytes(String hex) {
        byte[] bytes = new byte[20];
        for (int i = 0; i < 20; i++) {
            bytes[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return bytes;
    }

    private static String bytesToHex(byte[] bytes) {
        char[] hex = new char[bytes.length * 2];
        final char[] digits = "0123456789abcdef".toCharArray();
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            hex[i * 2] = digits[v >>> 4];
            hex[i * 2 + 1] = digits[v & 0x0F];
        }
        return new String(hex);
    }

    private static String percentEncodeRaw(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 3);
        for (byte b : bytes) {
            int v = b & 0xFF;
            boolean unreserved = (v >= 'A' && v <= 'Z') || (v >= 'a' && v <= 'z')
                    || (v >= '0' && v <= '9') || v == '-' || v == '_' || v == '.' || v == '~';
            if (unreserved) {
                sb.append((char) v);
            } else {
                sb.append(String.format("%%%02X", v));
            }
        }
        return sb.toString();
    }
}
