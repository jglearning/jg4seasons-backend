package com.jglearning.jg4seasons.academy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.academy.api.AcademyDirectory;
import com.jglearning.jg4seasons.academy.api.WordTestClassScope;
import com.jglearning.jg4seasons.academy.api.WordTestGrading;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** 학원별 단어시험 켜기: settings JSON의 features.wordTest가 JSON true일 때만 켜짐. 기본은 꺼짐 */
@IntegrationTest
@Transactional
class AcademyWordTestFeatureTest {

    @Autowired
    AcademyDirectory academies;

    @Autowired
    JdbcTemplate jdbc;

    long academyId;

    @BeforeEach
    void setUp() {
        academyId = new TestData(jdbc).academy("시험 학원");
    }

    @Test
    void features_wordTest가_true면_켜진다() {
        settings("{\"timezone\":\"Asia/Seoul\",\"features\":{\"wordTest\":true}}");

        assertThat(academies.wordTestEnabled(academyId)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"timezone\":\"Asia/Seoul\"}",
                "{\"features\":null}",
                "{\"features\":{}}",
                "{\"features\":{\"wordTest\":false}}",
                "{\"features\":{\"wordTest\":null}}",
            })
    void 키가_없거나_null_false면_꺼져_있다(String json) {
        settings(json);

        assertThat(academies.wordTestEnabled(academyId)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"features\":{\"wordTest\":\"true\"}}",
                "{\"features\":{\"wordTest\":1}}",
                "{\"features\":true}",
                "{\"features\":[\"wordTest\"]}",
                "[]",
            })
    void 형식이_틀리면_조용히_끄지_않고_데이터_오류(String json) {
        // 운영은 SQL로 직접 켠다 — 문자열 "true" 같은 입력 실수가 "켰는데 안 보인다"로 묻히지 않게(500 + ERROR 로그)
        settings(json);

        assertThatThrownBy(() -> academies.wordTestEnabled(academyId)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void settings가_없으면_꺼져_있다() {
        jdbc.update("update academy set settings = null where id = ?", academyId);

        assertThat(academies.wordTestEnabled(academyId)).isFalse();
    }

    @Test
    void 없는_학원은_데이터_오류() {
        assertThatThrownBy(() -> academies.wordTestEnabled(-1)).isInstanceOf(IllegalStateException.class);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"timezone\":\"Asia/Seoul\"}",
                "{\"wordTest\":null}",
                "{\"wordTest\":{}}",
                "{\"wordTest\":{\"grading\":null}}",
                "{\"wordTest\":{\"grading\":\"self\"}}",
            })
    void 채점_방식이_없으면_스스로_채점(String json) {
        // ADR 0052: 설정이 빠진 학원에서 AI 채점이 돌지 않게 기본은 self
        settings(json);

        assertThat(academies.wordTestGrading(academyId)).isEqualTo(WordTestGrading.SELF);
    }

    @Test
    void 채점_방식_ai() {
        settings("{\"features\":{\"wordTest\":true},\"wordTest\":{\"grading\":\"ai\"}}");

        assertThat(academies.wordTestGrading(academyId)).isEqualTo(WordTestGrading.AI);
    }

    @Test
    void settings가_없으면_스스로_채점() {
        jdbc.update("update academy set settings = null where id = ?", academyId);

        assertThat(academies.wordTestGrading(academyId)).isEqualTo(WordTestGrading.SELF);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"wordTest\":{\"grading\":\"AI\"}}",
                "{\"wordTest\":{\"grading\":\"manual\"}}",
                "{\"wordTest\":{\"grading\":1}}",
                "{\"wordTest\":\"ai\"}",
                "{\"wordTest\":[\"ai\"]}",
            })
    void 채점_방식_형식이_틀리면_데이터_오류(String json) {
        // 오타("AI")가 조용히 self로 바뀌면 AI로 켠 줄 아는 학원에서 학생이 정답을 보게 된다
        settings(json);

        assertThatThrownBy(() -> academies.wordTestGrading(academyId)).isInstanceOf(IllegalStateException.class);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"timezone\":\"Asia/Seoul\"}",
                "{\"wordTest\":null}",
                "{\"wordTest\":{}}",
                "{\"wordTest\":{\"classIds\":null}}",
            })
    void 허용_반이_없으면_학원_전체(String json) {
        settings(json);

        assertThat(academies.wordTestClassScope(academyId)).isInstanceOf(WordTestClassScope.All.class);
    }

    @Test
    void settings가_없으면_허용_반도_학원_전체() {
        jdbc.update("update academy set settings = null where id = ?", academyId);

        assertThat(academies.wordTestClassScope(academyId)).isInstanceOf(WordTestClassScope.All.class);
    }

    @Test
    void 허용_반은_적힌_반들() {
        settings("{\"wordTest\":{\"classIds\":[3,5]}}");

        assertThat(academies.wordTestClassScope(academyId)).isEqualTo(new WordTestClassScope.Only(Set.of(3L, 5L)));
    }

    @Test
    void 빈_배열은_아무_반도_아니다() {
        // 학원 전체로 읽으면 동의를 받지 않은 반까지 열린다
        settings("{\"wordTest\":{\"classIds\":[]}}");

        assertThat(academies.wordTestClassScope(academyId)).isEqualTo(new WordTestClassScope.Only(Set.of()));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"wordTest\":{\"classIds\":\"3\"}}",
                "{\"wordTest\":{\"classIds\":3}}",
                "{\"wordTest\":{\"classIds\":[3,\"x\"]}}",
                "{\"wordTest\":{\"classIds\":[\"3\"]}}",
                "{\"wordTest\":{\"classIds\":[1.5]}}",
                "{\"wordTest\":{\"classIds\":[null]}}",
                "{\"wordTest\":\"x\"}",
            })
    void 허용_반_형식이_틀리면_데이터_오류(String json) {
        settings(json);

        assertThatThrownBy(() -> academies.wordTestClassScope(academyId)).isInstanceOf(IllegalStateException.class);
    }

    /** 열쇠 오타는 "설정 없음"(학원 전체·self)과 구분할 수 없다 — 동의 없는 반이 열리지 않게 모르는 열쇠를 거부(#127 리뷰 1) */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"wordTest\":{\"classIDs\":[3]}}",
                "{\"wordTest\":{\"grading\":\"self\",\"classIdx\":[3]}}",
                "{\"wordTest\":{\"Grading\":\"ai\"}}",
            })
    void wordTest의_모르는_열쇠는_데이터_오류(String json) {
        settings(json);

        assertThatThrownBy(() -> academies.wordTestClassScope(academyId)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> academies.wordTestGrading(academyId)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void 아는_열쇠_둘은_함께_쓸_수_있다() {
        settings("{\"wordTest\":{\"grading\":\"ai\",\"classIds\":[3]}}");

        assertThat(academies.wordTestGrading(academyId)).isEqualTo(WordTestGrading.AI);
        assertThat(academies.wordTestClassScope(academyId)).isEqualTo(new WordTestClassScope.Only(Set.of(3L)));
    }

    private void settings(String json) {
        jdbc.update("update academy set settings = ? where id = ?", json, academyId);
    }
}
