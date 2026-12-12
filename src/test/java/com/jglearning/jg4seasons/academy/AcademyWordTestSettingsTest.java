package com.jglearning.jg4seasons.academy;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.academy.api.AcademyDirectory;
import com.jglearning.jg4seasons.academy.api.AcademyWordTestSettings;
import com.jglearning.jg4seasons.academy.api.WordTestClassScope;
import com.jglearning.jg4seasons.academy.api.WordTestGrading;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 운영자 단어시험 설정 쓰기(#142): features.wordTest와 wordTest 객체만 바꾸고 settings의 다른 열쇠는 그대로 둔다 */
@IntegrationTest
@Transactional
class AcademyWordTestSettingsTest {

    @Autowired
    AcademyWordTestSettings settings;

    @Autowired
    AcademyDirectory academies;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JsonMapper jsonMapper;

    long academyId;

    @BeforeEach
    void setUp() {
        academyId = new TestData(jdbc).academy("설정 학원");
    }

    @Test
    void 다른_열쇠는_그대로_두고_세_칸만_바꾼다() {
        put("{\"timezone\":\"Asia/Tokyo\",\"features\":{\"talk\":true,\"talkEntitled\":true}}");

        settings.replace(academyId, true, WordTestGrading.AI, new WordTestClassScope.Only(Set.of(9L, 3L)));

        JsonNode saved = saved();
        assertThat(saved.get("timezone").asString()).isEqualTo("Asia/Tokyo");
        assertThat(saved.get("features").get("talk").booleanValue()).isTrue();
        assertThat(saved.get("features").get("talkEntitled").booleanValue()).isTrue();
        assertThat(saved.get("features").get("wordTest").booleanValue()).isTrue();
        assertThat(saved.get("wordTest")).isEqualTo(jsonMapper.readTree("{\"grading\":\"ai\",\"classIds\":[3,9]}"));
    }

    @Test
    void settings가_비어_있어도_만든다() {
        jdbc.update("update academy set settings = null where id = ?", academyId);

        settings.replace(academyId, false, WordTestGrading.SELF, new WordTestClassScope.Only(Set.of()));

        JsonNode saved = saved();
        assertThat(saved.get("features").get("wordTest").booleanValue()).isFalse();
        assertThat(saved.get("wordTest")).isEqualTo(jsonMapper.readTree("{\"grading\":\"self\",\"classIds\":[]}"));
        assertThat(academies.wordTestClassScope(academyId)).isEqualTo(new WordTestClassScope.Only(Set.of()));
    }

    @Test
    void 같은_트랜잭션의_다음_읽기가_바뀐_값을_본다() {
        put("{\"timezone\":\"Asia/Seoul\"}");
        assertThat(academies.wordTestEnabled(academyId)).isFalse(); // 엔티티를 먼저 읽어 둔다

        settings.replace(academyId, true, WordTestGrading.AI, new WordTestClassScope.Only(Set.of(1L)));

        assertThat(academies.wordTestEnabled(academyId)).isTrue();
        assertThat(academies.wordTestGrading(academyId)).isEqualTo(WordTestGrading.AI);
        assertThat(academies.wordTestClassScope(academyId)).isEqualTo(new WordTestClassScope.Only(Set.of(1L)));
    }

    @Test
    void features가_JSON_null이면_객체로_만든다() {
        put("{\"timezone\":\"Asia/Seoul\",\"features\":null}");

        settings.replace(academyId, true, WordTestGrading.SELF, new WordTestClassScope.Only(Set.of(1L)));

        JsonNode saved = saved();
        assertThat(saved.get("features")).isEqualTo(jsonMapper.readTree("{\"wordTest\":true}"));
        assertThat(saved.get("timezone").asString()).isEqualTo("Asia/Seoul");
    }

    @Test
    void 기존_wordTest의_grading과_반을_바꾼다() {
        put("{\"features\":{\"wordTest\":true},\"wordTest\":{\"grading\":\"ai\",\"classIds\":[1]}}");

        settings.replace(academyId, true, WordTestGrading.SELF, new WordTestClassScope.Only(Set.of(2L)));

        assertThat(saved().get("wordTest")).isEqualTo(jsonMapper.readTree("{\"grading\":\"self\",\"classIds\":[2]}"));
    }

    @Test
    void 쓰기가_만드는_wordTest_열쇠는_읽기가_아는_열쇠와_같다() {
        // 읽기에만 열쇠를 더하면 운영자 PUT 한 번에 그 열쇠가 조용히 지워진다(쓰기는 wordTest 객체를 통째로 바꿈) — #142 리뷰 8
        put("{\"timezone\":\"Asia/Seoul\"}");

        settings.replace(academyId, true, WordTestGrading.SELF, new WordTestClassScope.Only(Set.of(1L)));

        assertThat(saved().get("wordTest").propertyNames())
                .containsExactlyInAnyOrderElementsOf(WordTestSettingKeys.ALL);
    }

    /** 요청 전에 넣는다 — 같은 트랜잭션의 JPA가 학원 행을 먼저 읽어 두면 JDBC 변경이 가려진다 */
    private void put(String json) {
        jdbc.update("update academy set settings = ? where id = ?", json, academyId);
    }

    private JsonNode saved() {
        return jsonMapper.readTree(
                jdbc.queryForObject("select settings from academy where id = ?", String.class, academyId));
    }
}
