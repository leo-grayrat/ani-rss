package ani.rss.util.other;

import cn.hutool.core.util.ReUtil;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EpisodeSuffixTest {
    private String episode(String title) {
        String match = ReUtil.get(RenameUtil.REG_STR, title, 2);
        return match == null ? null : ReUtil.get("\\d+(\\.5)?", match, 0);
    }

    @Test
    void recognizesCommonSuffixes() {
        assertEquals("13", episode("【喵萌奶茶屋】★01月新番★[pet][13End][1080p][繁體][招募翻譯]"));
        assertEquals("49", episode("[雪飘工作室][Star☆Twinkle_Precure/スター☆トゥインクルプリキュア][49_END][720p][简体内嵌]"));
        assertEquals("19", episode("[FLsnow][Fate/Grand Order][19rev][720p][简体内嵌]"));
        assertEquals("12", episode("[Group] Anime [12END][1080P]"));
        assertEquals("45", episode("[雪飘工作室][Healin'Good Precure/ヒーリングっど♥プリキュア][45_完][720p][简体内嵌]"));
        assertEquals("12", episode("[Group] Anime [12 Fin][1080P]"));
        assertEquals("12", episode("[Group] Anime 第12集 - End [1080P]"));
        assertEquals("01.5", episode("[Group] Anime [01.5v2][1080P]"));
        assertEquals("01", episode("[Group] Anime [01V3][1080P]"));
        assertEquals("21", episode("[FLsnow][Fate/Grand Order -绝对魔兽战线巴比伦尼亚-][21 Fin][1080p][简繁外挂]"));
        assertEquals("01", episode("[Group] Anime [01v2 End][1080P]"));
        assertEquals("12", episode("[Group] Anime [12_End][1080P]"));
        assertEquals("12", episode("[Group] Anime [12_rev][1080P]"));
        assertEquals("01.5", episode("[Group] Anime [01.5_END][1080P]"));
    }

    @Test
    void doesNotRecognizeRangesOrUnrelatedTagsAsSingleEpisodes() {
        assertNull(episode("[Group] Anime [01-12 END][1080P]"));
        assertNull(episode("[Group] Anime [06-07 END][1080P]"));
        assertNull(episode("[Group] Anime [06-07][1080P]"));
        assertNull(episode("[Group] Anime [2024Movie][1080P]"));
        assertNull(episode("[Group] Anime [12preview][1080P]"));
    }
}
