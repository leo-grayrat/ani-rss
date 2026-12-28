package ani.rss.entity;

import ani.rss.commons.GsonStatic;
import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AnimeGardenSubjectTest {
    @Test
    void deserializesLiveSubjectsWithSearchIncludeAndMissingKeywords() {
        String json = """
                [
                  {
                    "id": 501963,
                    "name": "无职转生 第三季 ～到了异世界就拿出真本事～",
                    "search": {
                      "include": [
                        "無職轉生Ⅲ ～異世界行ったら本気だす～",
                        "Mushoku Tensei: Jobless Reincarnation Season 3",
                        "Mushoku Tensei S3"
                      ],
                      "after": 1782835200000
                    },
                    "activedAt": "2026-07-03T16:00:00.000Z",
                    "isArchived": false
                  },
                  {
                    "id": 545917,
                    "name": "画完这个再去死",
                    "search": {
                      "include": [
                        "これ描いて死ね",
                        "Kore Kaite Shine",
                        "Draw This, Then Die!"
                      ]
                    },
                    "activedAt": "2026-07-02T16:00:00.000Z",
                    "isArchived": false
                  }
                ]
                """;
        JsonArray arr = JsonParser.parseString(json).getAsJsonArray();
        List<AnimeGarden.Subject> subjects = GsonStatic.fromJsonList(arr, AnimeGarden.Subject.class);

        assertEquals(2, subjects.size());
        assertNull(subjects.get(0).getKeywords());
        assertNotNull(subjects.get(0).getSearch());
        assertTrue(subjects.get(0).getSearch().getInclude().contains("Mushoku Tensei S3"));
        assertTrue(subjects.get(1).getSearch().getInclude().contains("Kore Kaite Shine"));
    }
}
