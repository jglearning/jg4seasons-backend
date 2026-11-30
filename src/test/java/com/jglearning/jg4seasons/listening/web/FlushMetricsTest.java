package com.jglearning.jg4seasons.listening.web;

import static com.jglearning.jg4seasons.listening.web.FlushTest.URL;
import static com.jglearning.jg4seasons.listening.web.FlushTest.body;
import static com.jglearning.jg4seasons.listening.web.FlushTest.newSession;
import static com.jglearning.jg4seasons.listening.web.FlushTest.seg;
import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.AuthCookieSupport;
import com.jglearning.jg4seasons.listening.segment.SegmentFilter;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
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
 * 받은 구간·버린 구간 카운터. 200 응답에 숨은 누락(dropped)을 서버에서 본다. 지표는 테스트끼리 이어지므로 요청 전후의 차이로 확인한다. 반·회차는 FlushTest와 같다.
 */
@IntegrationTest
@Transactional
class FlushMetricsTest {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AuthCookieSupport cookies;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MutableClock clock;

    @Autowired
    MeterRegistry registry;

    TestData data;
    long academyId;
    long classId;
    long studentId;
    long track;
    Map<String, Long> tomorrowTracks;

    /** 카운터 둘의 값, 또는 요청 하나로 늘어난 양 */
    record Segments(double received, double dropped) {}

    @BeforeEach
    void setUp() {
        clock.set(FlushTest.NOON);
        data = new TestData(jdbc);
        academyId = data.academy("테스트 학원");
        classId = data.clazz(academyId, "L2-B1", "겨울 그린 A반", TestData.uniqueAccessCode(), "active");
        studentId = data.student(academyId, "김학생");
        data.enroll(classId, studentId);
        data.session(classId, 5, "L2-B1-05", LocalDate.of(2026, 11, 10), "scheduled");
        data.session(classId, 6, "L2-B1-06", LocalDate.of(2026, 11, 11), "scheduled");
        track = data.lessonContent("L2-B1-05", 2, 2, List.of("us_m", "us_w")).get("p1:us_w");
        tomorrowTracks = data.lessonContent("L2-B1-06", 1, 1, List.of("us_w"));
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    private Segments now() {
        return new Segments(
                value("jg4seasons.listening.segments.received"), value("jg4seasons.listening.segments.dropped"));
    }

    private double value(String name) {
        Counter counter = registry.find(name).counter();
        return counter == null ? 0 : counter.count();
    }

    private static Segments increase(Segments before, Segments after) {
        return new Segments(after.received() - before.received(), after.dropped() - before.dropped());
    }

    /** 요청 하나를 보내 상태 코드를 확인하고 늘어난 양을 돌려준다 */
    private Segments sent(long student, String json, int status) {
        Segments before = now();
        assertThat(flush(student, json)).hasStatus(status);
        return increase(before, now());
    }

    private MvcTestResult flush(long student, String json) {
        return mvc.post()
                .uri(URL)
                .contentType(MediaType.APPLICATION_JSON)
                .cookie(cookies.studentAccess(student, academyId), AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE)
                .content(json)
                .exchange();
    }

    @Test
    void 정상_구간은_received만_센다() {
        assertThat(sent(studentId, body(newSession(), track, seg(0, 1000), seg(1000, 2000)), 200))
                .isEqualTo(new Segments(2, 0));
    }

    @Test
    void 예순초가_넘는_구간은_둘_다_센다() {
        // 트랙이 짧으면 길이를 넘어서도 버려진다. 60초 제한만 걸리게 61초로 늘린다
        jdbc.update("update track set duration_ms = 61000 where id = ?", track);
        Segments before = now();

        MvcTestResult result = flush(studentId, body(newSession(), track, seg(0, SegmentFilter.MAX_LENGTH_MS + 1)));

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.dropped").isEqualTo(1);
        assertThat(increase(before, now())).isEqualTo(new Segments(1, 1));
        assertThat(sent(studentId, body(newSession(), track, seg(0, SegmentFilter.MAX_LENGTH_MS)), 200))
                .as("60초까지는 받는다")
                .isEqualTo(new Segments(1, 0));
    }

    @Test
    void 정상_중복_재전송은_received만_센다() {
        String same = body(newSession(), track, seg(0, 1000));
        assertThat(sent(studentId, same, 200)).isEqualTo(new Segments(1, 0));
        Segments before = now();

        MvcTestResult again = flush(studentId, same);

        assertThat(again).hasStatusOk();
        assertThat(again).bodyJson().extractingPath("$.dropped").isEqualTo(0);
        assertThat(increase(before, now())).isEqualTo(new Segments(1, 0));
    }

    @Test
    void 쉰한_번째_구간과_null_구간도_센다() {
        int[][] segments = new int[SegmentFilter.MAX_SEGMENTS + 1][];
        for (int i = 0; i < segments.length; i++) {
            segments[i] = seg(i * 100, i * 100 + 50);
        }
        String withNull = body(newSession(), track).replace("\"segments\":[]", "\"segments\":[null]");
        assertThat(withNull).contains("[null]");

        assertThat(sent(studentId, body(newSession(), track, segments), 200)).isEqualTo(new Segments(51, 1));
        assertThat(sent(studentId, withNull, 200)).isEqualTo(new Segments(1, 1));
    }

    @Test
    void 실패한_4xx_요청은_세지_않는다() {
        long other = data.student(academyId, "이학생");
        data.enroll(classId, other);
        String othersSession = newSession();
        assertThat(flush(other, body(othersSession, track, seg(0, 1000)))).hasStatusOk();
        Segments none = new Segments(0, 0);

        assertThat(sent(studentId, body(othersSession, track, seg(0, 1000)), 400))
                .as("다른 학생의 세션")
                .isEqualTo(none);
        assertThat(sent(studentId, body(newSession(), 999_999_999L, seg(0, 1000)), 404))
                .as("없는 트랙")
                .isEqualTo(none);
        assertThat(sent(studentId, body(newSession(), tomorrowTracks.get("p1:us_w"), seg(0, 1000)), 423))
                .as("내일 회차")
                .isEqualTo(none);

        Segments before = now();
        assertThat(mvc.post()
                        .uri(URL)
                        .contentType(MediaType.TEXT_PLAIN)
                        .cookie(cookies.studentAccess(studentId, academyId), AuthCookieSupport.csrf())
                        .content(body(newSession(), track, seg(0, 1000)))
                        .exchange())
                .hasStatus(403);
        assertThat(increase(before, now())).as("CSRF 없음").isEqualTo(none);
    }
}
