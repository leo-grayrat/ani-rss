package ani.rss.service;

import org.junit.jupiter.api.Test;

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
}
