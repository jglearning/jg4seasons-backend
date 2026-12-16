package com.jglearning.jg4seasons.system.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.auth.UserRole;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;

/**
 * 운영자 학원 단어시험 설정(#142). PUT은 classIds null(학원 전체) 거부, 켜면서 빈 배열 거부, 다른 학원 반 404, 새로 넣는 반만 진행 중 검사. 감사
 * WORD_TEST_SETTINGS_SET
 */
@IntegrationTest
@Transactional
class SystemWordTestSettingsTest {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AuthCookieSupport cookies;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MutableClock clock;

    TestData data;
    long operatorId;
    long academyId;
    long classA;
    long classB;
    long classC;
    long classD;
    long otherClass;
    long studentA;
    long studentB;

    @BeforeEach
    void setUp() {
        clock.set(Instant.parse("2026-12-12T03:00:00Z"));
        data = new TestData(jdbc);
        operatorId = data.operator("운영자");
        academyId = data.academy("단어시험 학원");
        classA = data.clazz(academyId, "L2-B1", "A반", TestData.uniqueAccessCode(), "active");
        classB = data.clazz(academyId, "L2-B1", "B반", TestData.uniqueAccessCode(), "active");
        classC = data.clazz(academyId, "L2-B1", "C반", TestData.uniqueAccessCode(), "finished");
        classD = data.clazz(academyId, "L2-B1", "D반", TestData.uniqueAccessCode(), "archived");
        studentA = data.student(academyId, "가");
        studentB = data.student(academyId, "나");
        data.enroll(classA, studentA);
        data.enroll(classA, data.student(academyId, "다"));
        data.enroll(classB, studentB);
        long other = data.academy("다른 학원");
        otherClass = data.clazz(other, "L2-B1", "X반", TestData.uniqueAccessCode(), "active");
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    @Test
    void 설정_없는_학원은_꺼짐_self_학원_전체이고_반은_진행_중만() {
        MvcTestResult result = get(operator(), academyId);

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.enabled").isEqualTo(false);
        assertThat(result).bodyJson().extractingPath("$.grading").isEqualTo("self");
        assertThat(result).bodyJson().extractingPath("$.classIds").isNull();
        assertThat(result)
                .bodyJson()
                .extractingPath("$.classes[*].id")
                .asArray()
                .containsExactly((int) classA, (int) classB);
        assertThat(result).bodyJson().extractingPath("$.classes[0].name").isEqualTo("A반");
        assertThat(result).bodyJson().extractingPath("$.classes[0].status").isEqualTo("active");
        assertThat(result)
                .bodyJson()
                .extractingPath("$.classes[0].studentCount")
                .isEqualTo(2);
    }

    @Test
    void classes에는_지금_고른_끝난_반도_나온다() {
        settings("{\"features\":{\"wordTest\":true},\"wordTest\":{\"grading\":\"ai\",\"classIds\":[" + classC + ","
                + classA + "]}}");

        MvcTestResult result = get(operator(), academyId);

        assertThat(result).bodyJson().extractingPath("$.enabled").isEqualTo(true);
        assertThat(result).bodyJson().extractingPath("$.grading").isEqualTo("ai");
        assertThat(result).bodyJson().extractingPath("$.classIds").asArray().containsExactly((int) classA, (int)
                classC);
        assertThat(result)
                .bodyJson()
                .extractingPath("$.classes[*].id")
                .asArray()
                .containsExactly((int) classA, (int) classB, (int) classC);
        assertThat(result).bodyJson().extractingPath("$.classes[2].status").isEqualTo("finished");
    }

    @Test
    void PUT으로_켜면_세_칸만_바뀌고_응답은_GET과_같다() throws Exception {
        settings("{\"timezone\":\"Asia/Seoul\",\"features\":{\"talk\":true}}");

        MvcTestResult result = put(
                operator(),
                academyId,
                "{\"enabled\":true,\"grading\":\"self\",\"classIds\":[" + classB + "," + classA + "," + classA + "]}");

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.enabled").isEqualTo(true);
        assertThat(result).bodyJson().extractingPath("$.classIds").asArray().containsExactly((int) classA, (int)
                classB);
        String body = result.getResponse().getContentAsString();
        MvcTestResult again = get(operator(), academyId);
        assertThat(again.getResponse().getContentAsString()).isEqualTo(body);
        assertThat(jdbc.queryForObject(
                        "select json_unquote(json_extract(settings, '$.timezone')) from academy where id = ?",
                        String.class,
                        academyId))
                .isEqualTo("Asia/Seoul");
        assertThat(jdbc.queryForObject(
                        "select json_extract(settings, '$.features.talk') from academy where id = ?",
                        String.class,
                        academyId))
                .isEqualTo("true");
    }

    @Test
    void 저장_직후_허용_반_학생만_단어시험_경로_통과() {
        assertThat(put(operator(), academyId, "{\"enabled\":true,\"grading\":\"self\",\"classIds\":[" + classA + "]}"))
                .hasStatusOk();

        assertThat(studentLessons(studentA)).hasStatusOk();
        MvcTestResult blocked = studentLessons(studentB);
        assertThat(blocked).hasStatus(404);
        assertThat(blocked).bodyJson().extractingPath("$.code").isEqualTo("FEATURE_DISABLED");
    }

    @Test
    void classIds_null이나_빠지면_400이고_그대로() {
        for (String body : List.of(
                "{\"enabled\":true,\"grading\":\"self\",\"classIds\":null}",
                "{\"enabled\":true,\"grading\":\"self\"}")) {
            MvcTestResult result = put(operator(), academyId, body);

            assertThat(result).hasStatus(400);
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("VALIDATION");
            assertThat(result).bodyJson().extractingPath("$.errors[0].field").isEqualTo("classIds");
        }
        assertThat(savedSettings()).isNull();
        assertThat(audits()).isZero();
    }

    @Test
    void 켜면서_빈_배열은_400_끄면서_빈_배열은_저장() {
        MvcTestResult on = put(operator(), academyId, "{\"enabled\":true,\"grading\":\"self\",\"classIds\":[]}");
        assertThat(on).hasStatus(400);
        assertThat(on).bodyJson().extractingPath("$.errors[0].field").isEqualTo("classIds");
        assertThat(on).bodyJson().extractingPath("$.detail").isEqualTo("단어시험을 쓸 반을 하나 이상 골라 주세요");
        assertThat(savedSettings()).isNull();
        assertThat(audits()).isZero();

        MvcTestResult off = put(operator(), academyId, "{\"enabled\":false,\"grading\":\"self\",\"classIds\":[]}");
        assertThat(off).hasStatusOk();
        assertThat(off).bodyJson().extractingPath("$.enabled").isEqualTo(false);
        assertThat(off).bodyJson().extractingPath("$.classIds").asArray().isEmpty();
    }

    @Test
    void 끄면서_보낸_반은_그대로_남고_학생은_막힌다() {
        MvcTestResult off =
                put(operator(), academyId, "{\"enabled\":false,\"grading\":\"self\",\"classIds\":[" + classA + "]}");

        assertThat(off).hasStatusOk();
        assertThat(off).bodyJson().extractingPath("$.enabled").isEqualTo(false);
        assertThat(off).bodyJson().extractingPath("$.classIds").asArray().containsExactly((int) classA);
        assertThat(jdbc.queryForObject(
                        "select cast(json_extract(settings, '$.wordTest.classIds') as char) from academy where id = ?",
                        String.class,
                        academyId))
                .isEqualTo("[" + classA + "]");
        MvcTestResult student = studentLessons(studentA);
        assertThat(student).hasStatus(404);
        assertThat(student).bodyJson().extractingPath("$.code").isEqualTo("FEATURE_DISABLED");
    }

    @Test
    void 다른_학원_반이_하나라도_섞이면_404이고_아무것도_안_바뀜() {
        MvcTestResult result = put(
                operator(),
                academyId,
                "{\"enabled\":true,\"grading\":\"self\",\"classIds\":[" + classA + "," + otherClass + "]}");

        assertThat(result).hasStatus(404);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("NOT_FOUND");
        assertThat(savedSettings()).isNull();
        assertThat(audits()).isZero();
    }

    @Test
    void 학원_전체에서_끝난_반을_넣으면_새로_넣는_반이라_400() {
        // 지금 학원 전체(목록 없음)면 보내는 반이 모두 새로 넣는 반
        MvcTestResult added = put(
                operator(),
                academyId,
                "{\"enabled\":true,\"grading\":\"self\",\"classIds\":[" + classA + "," + classC + "]}");
        assertThat(added).hasStatus(400);
        assertThat(added).bodyJson().extractingPath("$.errors[0].field").isEqualTo("classIds");
        assertThat(added).bodyJson().extractingPath("$.detail").isEqualTo("진행 중인 반만 새로 고를 수 있어요");
        assertThat(savedSettings()).isNull();

        // 보관 반도 진행 중이 아니다(화면 목록에는 없지만 직접 보낸 요청)
        MvcTestResult archived = put(
                operator(),
                academyId,
                "{\"enabled\":true,\"grading\":\"self\",\"classIds\":[" + classA + "," + classD + "]}");
        assertThat(archived).hasStatus(400);
        assertThat(archived).bodyJson().extractingPath("$.errors[0].field").isEqualTo("classIds");
        assertThat(savedSettings()).isNull();
        assertThat(audits()).isZero();
    }

    @Test
    void 이미_목록에_있던_끝난_반은_그대로_둘_수_있다() {
        settings(
                "{\"features\":{\"wordTest\":true},\"wordTest\":{\"grading\":\"self\",\"classIds\":[" + classC + "]}}");
        MvcTestResult kept = put(
                operator(),
                academyId,
                "{\"enabled\":true,\"grading\":\"ai\",\"classIds\":[" + classA + "," + classC + "]}");
        assertThat(kept).hasStatusOk();
        assertThat(kept).bodyJson().extractingPath("$.classIds").asArray().containsExactly((int) classA, (int) classC);
        assertThat(kept).bodyJson().extractingPath("$.grading").isEqualTo("ai");
        assertThat(jdbc.queryForObject(
                        "select json_unquote(json_extract(settings, '$.wordTest.grading')) from academy where id = ?",
                        String.class,
                        academyId))
                .isEqualTo("ai");
    }

    @Test
    void 응답_classes는_바꾼_뒤_목록으로_거른다() {
        // 끝난 반 C를 목록에서 빼면 응답 체크 목록에서도 빠진다(화면은 응답을 그대로 다시 그림)
        settings(
                "{\"features\":{\"wordTest\":true},\"wordTest\":{\"grading\":\"self\",\"classIds\":[" + classC + "]}}");

        MvcTestResult result =
                put(operator(), academyId, "{\"enabled\":true,\"grading\":\"self\",\"classIds\":[" + classA + "]}");

        assertThat(result).hasStatusOk();
        assertThat(result)
                .bodyJson()
                .extractingPath("$.classes[*].id")
                .asArray()
                .containsExactly((int) classA, (int) classB);
    }

    @Test
    void 같은_값으로_두_번_보내도_감사는_두_건() {
        String body = "{\"enabled\":true,\"grading\":\"self\",\"classIds\":[" + classA + "]}";
        assertThat(put(operator(), academyId, body)).hasStatusOk();
        assertThat(put(operator(), academyId, body)).hasStatusOk();

        assertThat(audits()).isEqualTo(2);
        String lastBefore = jdbc.queryForObject(
                "select cast(json_extract(detail, '$.before') as char) from audit_log where academy_id = ?"
                        + " and action = 'WORD_TEST_SETTINGS_SET' order by id desc limit 1",
                String.class,
                academyId);
        String lastAfter = jdbc.queryForObject(
                "select cast(json_extract(detail, '$.after') as char) from audit_log where academy_id = ?"
                        + " and action = 'WORD_TEST_SETTINGS_SET' order by id desc limit 1",
                String.class,
                academyId);
        assertThat(lastBefore).isEqualTo(lastAfter);
    }

    @Test
    void 감사는_전후_값으로_1건() {
        assertThat(put(operator(), academyId, "{\"enabled\":true,\"grading\":\"self\",\"classIds\":[" + classA + "]}"))
                .hasStatusOk();

        assertThat(audits()).isEqualTo(1);
        assertThat(audit("concat(target_type, ':', target_id, ':', actor_id)"))
                .isEqualTo("academy:" + academyId + ":" + operatorId);
        assertThat(audit("json_extract(detail, '$.before.enabled')")).isEqualTo("false");
        assertThat(audit("json_extract(detail, '$.before.grading')")).isEqualTo("\"self\"");
        assertThat(audit("json_type(json_extract(detail, '$.before.classIds'))"))
                .isEqualTo("NULL");
        assertThat(audit("json_extract(detail, '$.after.enabled')")).isEqualTo("true");
        assertThat(audit("json_extract(detail, '$.after.grading')")).isEqualTo("\"self\"");
        assertThat(audit("json_extract(detail, '$.after.classIds')")).isEqualTo("[" + classA + "]");
    }

    @Test
    void 채점_방식을_view로_저장하고_감사에_전후_값() {
        MvcTestResult result =
                put(operator(), academyId, "{\"enabled\":true,\"grading\":\"view\",\"classIds\":[" + classA + "]}");

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.grading").isEqualTo("view");
        assertThat(jdbc.queryForObject(
                        "select json_unquote(json_extract(settings, '$.wordTest.grading')) from academy where id = ?",
                        String.class,
                        academyId))
                .isEqualTo("view");
        assertThat(get(operator(), academyId))
                .bodyJson()
                .extractingPath("$.grading")
                .isEqualTo("view");
        assertThat(audit("json_extract(detail, '$.before.grading')")).isEqualTo("\"self\"");
        assertThat(audit("json_extract(detail, '$.after.grading')")).isEqualTo("\"view\"");
    }

    @Test
    void 형식이_틀리면_400() {
        String many = LongStream.rangeClosed(1, 201).mapToObj(Long::toString).collect(Collectors.joining(","));
        for (String body : List.of(
                "{\"enabled\":true,\"grading\":\"AI\",\"classIds\":[" + classA + "]}",
                "{\"enabled\":true,\"grading\":\"x\",\"classIds\":[" + classA + "]}",
                "{\"enabled\":true,\"grading\":\"View\",\"classIds\":[" + classA + "]}",
                "{\"enabled\":true,\"grading\":\"none\",\"classIds\":[" + classA + "]}",
                "{\"grading\":\"self\",\"classIds\":[" + classA + "]}",
                "{\"enabled\":true,\"classIds\":[" + classA + "]}",
                "{\"enabled\":true,\"grading\":\"self\",\"classIds\":[0]}",
                "{\"enabled\":true,\"grading\":\"self\",\"classIds\":[null]}",
                "{\"enabled\":true,\"grading\":\"self\",\"classIds\":[" + many + "]}")) {
            MvcTestResult result = put(operator(), academyId, body);

            assertThat(result).as(body).hasStatus(400);
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("VALIDATION");
        }
        assertThat(audits()).isZero();
    }

    @Test
    void 관리자_교사는_403() {
        long adminId = data.staff(academyId, "관리자", "admin");
        long teacherId = data.staff(academyId, "교사", "teacher");
        String body = "{\"enabled\":true,\"grading\":\"self\",\"classIds\":[" + classA + "]}";

        for (Cookie staff : List.of(
                cookies.access(adminId, UserRole.ADMIN, academyId),
                cookies.access(teacherId, UserRole.TEACHER, academyId))) {
            assertThat(get(staff, academyId)).hasStatus(403);
            assertThat(put(staff, academyId, body)).hasStatus(403);
        }
    }

    @Test
    void 비활성_운영자는_401_쿠키_없으면_401() {
        String body = "{\"enabled\":true,\"grading\":\"self\",\"classIds\":[" + classA + "]}";
        assertThat(mvc.get().uri(url(academyId))).hasStatus(401);

        jdbc.update("update `user` set status = 'inactive' where id = ?", operatorId);

        assertThat(get(operator(), academyId)).hasStatus(401);
        assertThat(put(operator(), academyId, body)).hasStatus(401);
        assertThat(savedSettings()).isNull();
    }

    @Test
    void 없는_학원은_404() {
        assertThat(get(operator(), 999_999_999L)).hasStatus(404);
        assertThat(put(
                        operator(),
                        999_999_999L,
                        "{\"enabled\":true,\"grading\":\"self\",\"classIds\":[" + classA + "]}"))
                .hasStatus(404);
    }

    @Test
    void CSRF_헤더_없는_PUT은_403() {
        MvcTestResult result = mvc.put()
                .uri(url(academyId))
                .cookie(operator(), AuthCookieSupport.csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":true,\"grading\":\"self\",\"classIds\":[" + classA + "]}")
                .exchange();

        assertThat(result).hasStatus(403);
        assertThat(savedSettings()).isNull();
    }

    private Cookie operator() {
        return cookies.operatorAccess(operatorId);
    }

    private static String url(long academy) {
        return "/api/v1/system/academies/" + academy + "/word-test";
    }

    private MvcTestResult get(Cookie access, long academy) {
        return mvc.get().uri(url(academy)).cookie(access).exchange();
    }

    private MvcTestResult put(Cookie access, long academy, String body) {
        return mvc.put()
                .uri(url(academy))
                .cookie(access, AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    private MvcTestResult studentLessons(long studentId) {
        return mvc.get()
                .uri("/api/v1/word-tests/lessons")
                .cookie(cookies.studentAccess(studentId, academyId))
                .exchange();
    }

    /** 요청 전에 넣는다 — 같은 트랜잭션의 JPA가 학원 행을 먼저 읽어 두면 JDBC 변경이 가려진다 */
    private void settings(String json) {
        jdbc.update("update academy set settings = ? where id = ?", json, academyId);
    }

    private String savedSettings() {
        return jdbc.queryForObject("select settings from academy where id = ?", String.class, academyId);
    }

    private int audits() {
        Integer n = jdbc.queryForObject(
                "select count(*) from audit_log where academy_id = ? and action = 'WORD_TEST_SETTINGS_SET'",
                Integer.class,
                academyId);
        return n == null ? 0 : n;
    }

    private String audit(String column) {
        return jdbc.queryForObject(
                "select " + column + " from audit_log where academy_id = ? and action = 'WORD_TEST_SETTINGS_SET'",
                String.class,
                academyId);
    }
}
