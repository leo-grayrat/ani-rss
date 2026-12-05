package ani.rss.util.other;

import org.junit.jupiter.api.Test;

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
}
