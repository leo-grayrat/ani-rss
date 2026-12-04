package ani.rss.service;

import ani.rss.entity.Config;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

@Service
public class ConnectionDiagnostics {
    private static final Pattern RANGE = Pattern.compile("^\\s*(\\d{1,5})\\s+(\\d{1,5})(?:\\s+\\*)?\\s*$");

    public List<String> localWarnings(Config config) {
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
        return warnings;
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
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
            boolean ipv6 = host.contains(":");
            if (isExcluded(port, ipv6 ? "ipv6" : "ipv4")
                    || ("localhost".equalsIgnoreCase(host) && isExcluded(port, "ipv6"))) {
                message += " Windows 的 TCP 排除范围包含该端口，可检查服务启动日志或更换端口。";
            }
        }
        warnings.add(message);
    }

    static boolean isLoopback(String host) {
        if (host == null) return false;
        return "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host)
                || "::1".equals(host) || "[::1]".equals(host);
    }

    static boolean containsPort(String output, int port) {
        return output.lines().map(RANGE::matcher).filter(matcher -> matcher.matches())
                .anyMatch(matcher -> port >= Integer.parseInt(matcher.group(1))
                        && port <= Integer.parseInt(matcher.group(2)));
    }

    private boolean isExcluded(int port, String family) {
        Process process = null;
        try {
            process = new ProcessBuilder("netsh", "interface", family, "show",
                    "excludedportrange", "protocol=tcp").redirectErrorStream(true).start();
            if (!process.waitFor(2, TimeUnit.SECONDS) || process.exitValue() != 0) return false;
            return containsPort(new String(process.getInputStream().readAllBytes(), Charset.defaultCharset()), port);
        } catch (IOException ignored) {
            return false;
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            if (process != null) process.destroyForcibly();
        }
    }
}
