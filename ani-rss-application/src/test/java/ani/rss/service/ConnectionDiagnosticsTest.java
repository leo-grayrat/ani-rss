package ani.rss.service;

import ani.rss.entity.Config;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.lang.reflect.Field;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class ConnectionDiagnosticsTest {
    @Test
    void parsesWindowsExcludedRangesWithoutDependingOnHeaderLanguage() {
        String output = "起始端口    结束端口\r\n"
                + "----------    --------\r\n"
                + "      8080        8179     *\r\n"
                + "      9000        9099\r\n";
        assertTrue(ConnectionDiagnostics.containsPort(output, 8080));
        assertTrue(ConnectionDiagnostics.containsPort(output, 8179));
        assertTrue(ConnectionDiagnostics.containsPort(output, 9050));
        assertFalse(ConnectionDiagnostics.containsPort(output, 8180));
        assertFalse(ConnectionDiagnostics.containsPort("Access denied", 8080));
    }

    @Test
    void onlyInspectsExplicitLoopbackAddresses() {
        assertTrue(ConnectionDiagnostics.isLoopback("localhost"));
        assertTrue(ConnectionDiagnostics.isLoopback("127.0.0.1"));
        assertTrue(ConnectionDiagnostics.isLoopback("127.0.0.2"));
        assertTrue(ConnectionDiagnostics.isLoopback("127.10.20.30"));
        assertTrue(ConnectionDiagnostics.isLoopback("0:0:0:0:0:0:0:1"));
        assertTrue(ConnectionDiagnostics.isLoopback("[::1]"));
        assertFalse(ConnectionDiagnostics.isLoopback("192.168.1.1"));
        assertFalse(ConnectionDiagnostics.isLoopback("localhost.example.org"));
        assertFalse(ConnectionDiagnostics.isLoopback(null));
    }

    @Test
    void detectsClosedPortAndInvalidatesCacheImmediatelyOnConfigChange() throws Exception {
        ConnectionDiagnostics diagnostics = new ConnectionDiagnostics();
        int closedPort;
        try (ServerSocket tmp = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            closedPort = tmp.getLocalPort();
        }

        Config closedConfig = new Config()
                .setDownloadToolType("qBittorrent")
                .setDownloadToolHost("http://127.0.0.1:" + closedPort)
                .setProxy(false);
        List<String> closedWarnings = diagnostics.localWarnings(closedConfig);
        assertEquals(1, closedWarnings.size());
        assertTrue(closedWarnings.get(0).contains("qBittorrent"));
        assertTrue(closedWarnings.get(0).contains("127.0.0.1:" + closedPort));

        try (ServerSocket openSocket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            int openPort = openSocket.getLocalPort();
            Config openConfig = new Config()
                    .setDownloadToolType("qBittorrent")
                    .setDownloadToolHost("http://127.0.0.1:" + openPort)
                    .setProxy(false);
            // Must invalidate cache immediately without waiting 30 seconds.
            assertTrue(diagnostics.localWarnings(openConfig).isEmpty());
        }
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void loadsRealWindowsExcludedPortRanges() throws Exception {
        ConnectionDiagnostics diagnostics = new ConnectionDiagnostics();
        diagnostics.loadExcludedRanges();

        Field ipv4Field = ConnectionDiagnostics.class.getDeclaredField("ipv4Ranges");
        ipv4Field.setAccessible(true);
        String ipv4Ranges = (String) ipv4Field.get(diagnostics);
        assertFalse(ipv4Ranges.isBlank(), "netsh ipv4 excludedportrange output should not be blank");

        Matcher m = Pattern.compile("(?m)^\\s*(\\d{1,5})\\s+(\\d{1,5})(?:\\s+\\*)?\\s*$").matcher(ipv4Ranges);
        assertTrue(m.find(), "expected at least one excluded port range on Windows host");
        int samplePort = Integer.parseInt(m.group(1));
        assertTrue(ConnectionDiagnostics.containsPort(ipv4Ranges, samplePort));
    }
}
