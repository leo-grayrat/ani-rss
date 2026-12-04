package ani.rss.util.other;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.ReUtil;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RssEpisodeRulesTest {
    private String episode(String title) {
        String group = ReUtil.get(RenameUtil.REG_STR, title, 2);
        return group == null ? null : ReUtil.get("\\d+(\\.5)?", group, 0);
    }

    @Test
    void existingSingleEpisodeAndRevisionSyntax() {
        assertEquals("01", episode("[Group] Anime [01][1080P]"));
        assertEquals("01", episode("[Group] Anime [01v2][1080P]"));
        assertEquals("01", episode("[Group] Anime [01V3][1080P]"));
        assertEquals("01", episode("[Group] Anime [01][V2][1080P]"));
        assertEquals("01.5", episode("[Group] Anime [01.5v2][1080P]"));
    }

    @Test
    void documentsCurrentRangeLimitations() {
        assertNull(episode("【澄空学园&动漫国字幕组】★10月新番[幻想水浒传][06-07][1080P][简体][MP4]"));
        assertEquals("06", episode("[Group] Anime - 06-07 [1080P]"));
        assertNull(episode("[Group] Anime [01v10][1080P]"));
    }

    @Test
    void sameEpisodeDeduplicationFollowsInputOrderNotVersion() {
        // ItemsUtil reads RSS in reverse order then keeps the last item for each episode.
        String v1 = "[Group] Anime [01][1080P]";
        String v2 = "[Group] Anime [01v2][1080P]";
        assertEquals(List.of(v2), CollUtil.distinct(List.of(v1, v2), this::episode, true));
        assertEquals(List.of(v1), CollUtil.distinct(List.of(v2, v1), this::episode, true));
    }
}
