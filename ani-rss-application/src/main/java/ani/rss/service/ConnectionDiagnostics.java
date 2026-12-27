package ani.rss.service;

import ani.rss.entity.Config;
import cn.hutool.system.SystemUtil;
import org.springframework.stereotype.Service;
import jakarta.annotation.PostConstruct;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

@Service
public class ConnectionDiagnostics {
    private static final Pattern RANGE = Pattern.compile("^\\s*(\\d{1,5})\\s+(\\d{1,5})(?:\\s+\\*)?\\s*$");

    private String ipv4Ranges = "";
    private String ipv6Ranges = "";

    @PostConstruct
    void loadExcludedRanges() {
        if (SystemUtil.getOsInfo().isWindows()) {
            ipv4Ranges = readExcludedRanges("ipv4");
            ipv6Ranges = readExcludedRanges("ipv6");
        }
    }

    private List<String> cachedWarnings;
    private String cachedKey;
    private long checkedAt;

    public synchronized List<String> localWarnings(Config config) {
        String key = configKey(config);
        if (cachedWarnings != null && key.equals(cachedKey)
                && System.nanoTime() - checkedAt < TimeUnit.SECONDS.toNanos(30)) {
            return cachedWarnings;
        }
        List<String> warnings = new ArrayList<>();
        try {
            URI uri = URI.create(config.getDownloadToolHost());
            int port = uri.getPort();
            if (port == -1) {
                port = "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
            }
            check(warnings, config.getDownloadToolType(), uri.getHost(), port);
        } catch (IllegalArgumentException | NullPointerException ignored) {
            // Configuration validation remains in the existing settings flow.
        }
        if (Boolean.TRUE.equals(config.getProxy())) {
            check(warnings, "代理", config.getProxyHost(), config.getProxyPort());
        }
        cachedKey = key;
        checkedAt = System.nanoTime();
        return cachedWarnings = List.copyOf(warnings);
    }

    private static String configKey(Config config) {
        return config.getDownloadToolType() + "|" + config.getDownloadToolHost()
                + "|" + Boolean.TRUE.equals(config.getProxy())
                + "|" + config.getProxyHost() + "|" + config.getProxyPort();
    }

    private void check(List<String> warnings, String service, String host, Integer port) {
        if (!isLoopback(host) || port == null || port < 1 || port > 65535) {
            return;
        }
        String address = host + ":" + port;
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 1000);
            return;
        } catch (IOException ignored) {
            // A TCP failure alone does not prove Windows reserved the port.
        }
        String message = service + "（" + address + "）无法建立连接，请检查服务是否启动及监听端口。";
        boolean ipv6 = host.contains(":");
        if (containsPort(ipv6 ? ipv6Ranges : ipv4Ranges, port)
                || ("localhost".equalsIgnoreCase(host) && containsPort(ipv6Ranges, port))) {
            message += " Windows 启动时读取的 TCP 排除范围包含该端口，可检查服务启动日志或更换端口。";
        }
        warnings.add(message);
    }

    static boolean isLoopback(String host) {
        if (host == null) return false;
        if ("localhost".equalsIgnoreCase(host)) return true;
        try {
            return InetAddress.ofLiteral(host).isLoopbackAddress();
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    static boolean containsPort(String output, int port) {
        return output.lines().map(RANGE::matcher).filter(matcher -> matcher.matches())
                .anyMatch(matcher -> port >= Integer.parseInt(matcher.group(1))
                        && port <= Integer.parseInt(matcher.group(2)));
    }

    private String readExcludedRanges(String family) {
        Process process = null;
        Path output = null;
        try {
            output = Files.createTempFile("ani-rss-netsh-", ".txt");
            process = new ProcessBuilder("netsh", "interface", family, "show",
                    "excludedportrange", "protocol=tcp")
                    .redirectErrorStream(true).redirectOutput(output.toFile()).start();
            if (!process.waitFor(2, TimeUnit.SECONDS) || process.exitValue() != 0) return "";
            return Files.readString(output, Charset.defaultCharset());
        } catch (IOException ignored) {
            return "";
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
            return "";
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
            if (output != null) {
                try {
                    Files.deleteIfExists(output);
                } catch (IOException ignored) {
                    output.toFile().deleteOnExit();
                }
            }
        }
    }
}
