package com.jglearning.jg4seasons.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.api.PreviewSessions;
import com.jglearning.jg4seasons.auth.token.IssuedTokens;
import com.jglearning.jg4seasons.auth.token.TokenIssuer;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.ResponseCookie;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.transaction.annotation.Transactional;

/** 미리보기 학생 쿠키 발급 + 이 기기 교사 세션 폐기(ADR 0047·0048). */
@IntegrationTest
@Transactional
@ExtendWith(OutputCaptureExtension.class)
class PreviewSessionServiceTest {

    @Autowired
    PreviewSessions sessions;

    @Autowired
    TokenIssuer tokens;

    @Autowired
    JwtDecoder decoder;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MutableClock clock;

    TestData data;
    long academyId;
    long teacherId;
    long previewId;

    @BeforeEach
    void setUp() {
        clock.set(Clock.systemUTC().instant().truncatedTo(ChronoUnit.SECONDS));
        data = new TestData(jdbc);
        academyId = data.academy("테스트 학원");
        teacherId = data.staff(academyId, "김교사", "teacher");
        previewId = data.previewStudent(academyId);
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    /** 교사가 한 기기에서 로그인했다: 그 기기의 세션 id(sid) */
    private long teacherDevice() {
        IssuedTokens issued = tokens.issue(teacherId, UserRole.TEACHER, academyId, "device");
        return AuthCookieSupport.sidOf(decoder, issued.access());
    }

    private boolean revoked(long refreshRowId) {
        return jdbc.queryForObject(
                "select revoked_at is not null from refresh_token where id = ?", Boolean.class, refreshRowId);
    }

    private int refreshRowsOf(long userId) {
        return jdbc.queryForObject("select count(*) from refresh_token where user_id = ?", Integer.class, userId);
    }

    private static ResponseCookie named(List<ResponseCookie> cookies, String name) {
        return cookies.stream()
                .filter(c -> c.getName().equals(name))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void 미리보기_학생_쿠키는_access_refresh_csrf이고_refresh는_2시간() {
        List<ResponseCookie> cookies = sessions.open(academyId, previewId, teacherId, teacherDevice(), "agent");

        assertThat(cookies).extracting(ResponseCookie::getName).contains("access", "refresh", "csrf");
        assertThat(named(cookies, "refresh").getMaxAge()).isEqualTo(Duration.ofHours(2));
        assertThat(decoder.decode(named(cookies, "access").getValue()).getSubject())
                .isEqualTo(Long.toString(previewId));
        assertThat(jdbc.queryForObject(
                        "select expires_at from refresh_token where user_id = ?", LocalDateTime.class, previewId))
                .isEqualTo(LocalDateTime.ofInstant(clock.instant().plus(Duration.ofHours(2)), ZoneOffset.UTC));
    }

    @Test
    void 교사_세션은_sid_행만_끊고_다른_기기는_그대로() {
        long deviceA = teacherDevice();
        long deviceB = teacherDevice();

        sessions.open(academyId, previewId, teacherId, deviceA, null);

        assertThat(revoked(deviceA)).isTrue();
        assertThat(revoked(deviceB)).isFalse();
    }

    @Test
    void sid가_없으면_교사_세션을_끊지_않고_진행하고_그렇게_로그에_남긴다(CapturedOutput output) {
        long device = teacherDevice();

        assertThat(sessions.open(academyId, previewId, teacherId, null, null)).isNotEmpty();

        assertThat(revoked(device)).isFalse();
        assertThat(output).contains("access has no sid, staff session kept staffId=" + teacherId);
    }

    @Test
    void sid_행이_이미_끊겼으면_그렇게_로그에_남긴다(CapturedOutput output) {
        long device = teacherDevice();
        // 시험 시계 기준 과거(DB now()는 시험 시계·세션 시간대와 어긋날 수 있다)
        LocalDateTime past = LocalDateTime.ofInstant(clock.instant().minusSeconds(60), ZoneOffset.UTC);
        jdbc.update("update refresh_token set revoked_at = ?, expires_at = ? where id = ?", past, past, device);

        assertThat(sessions.open(academyId, previewId, teacherId, device, null)).isNotEmpty();

        assertThat(output).contains("staff session not live staffId=" + teacherId + " sid=" + device);
    }

    @Test
    void 끊으면_끊지_못했다는_로그는_없다(CapturedOutput output) {
        long device = teacherDevice();

        sessions.open(academyId, previewId, teacherId, device, null);

        assertThat(output).doesNotContain("staff session not live staffId=" + teacherId + " ");
    }

    @Test
    void 다른_사람의_sid면_끊지_않음() {
        long otherTeacher = data.staff(academyId, "이교사", "teacher");
        long othersDevice = AuthCookieSupport.sidOf(
                decoder,
                tokens.issue(otherTeacher, UserRole.TEACHER, academyId, null).access());

        sessions.open(academyId, previewId, teacherId, othersDevice, null);

        assertThat(revoked(othersDevice)).isFalse();
    }

    private void assertRefused(long studentId, long academy) {
        long device = teacherDevice();

        assertThatThrownBy(() -> sessions.open(academy, studentId, teacherId, device, null))
                .isInstanceOf(IllegalStateException.class);
        assertThat(refreshRowsOf(studentId)).isZero();
        assertThat(revoked(device)).as("거부하면 교사 세션도 그대로").isFalse();
    }

    @Test
    void 실제_학생_id면_거부() {
        assertRefused(data.student(academyId, "김학생"), academyId);
    }

    @Test
    void 교사_id면_거부() {
        assertRefused(data.staff(academyId, "박교사", "teacher"), academyId);
    }

    @Test
    void 다른_학원_미리보기_학생이면_거부() {
        assertRefused(data.previewStudent(data.academy("다른 학원")), academyId);
    }

    @Test
    void 비활성_미리보기_학생이면_거부() {
        jdbc.update("update `user` set status = 'inactive' where id = ?", previewId);

        assertRefused(previewId, academyId);
    }
}
