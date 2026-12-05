package com.jglearning.jg4seasons.teacher;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.TestData;
import com.jglearning.jg4seasons.auth.UserRole;
import com.jglearning.jg4seasons.auth.token.TokenIssuer;
import com.jglearning.jg4seasons.infra.audio.AudioScope;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** 첫 들어가기: 같은 트랜잭션에서 미리보기 학생을 만든 직후 음원 범위를 계산해도 그 반 권만(ADR 0031·0047). */
@IntegrationTest
@Transactional
class PreviewAudioScopeTest {

    @Autowired
    PreviewStudentService previews;

    @Autowired
    TokenIssuer tokens;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void 사용권_적용_학원에서_방금_만든_미리보기_학생도_그_반_권만() {
        TestData data = new TestData(jdbc);
        long academyId = data.academy("연계 학원");
        data.enforceLicenses(academyId);
        data.license(academyId, "L2-B1", LocalDate.of(2000, 1, 1), LocalDate.of(2999, 12, 31), 30);
        long classId = data.clazz(academyId, "L2-B1", "L2-B1 반", TestData.uniqueAccessCode(), "active");
        long teacherId = data.staff(academyId, "교사", "teacher");
        data.assignTeacher(classId, teacherId);

        long previewId = previews.ensure(academyId, teacherId, classId);

        assertThat(tokens.issue(previewId, UserRole.PREVIEW_STUDENT, academyId, null)
                        .audioScope())
                .isEqualTo(AudioScope.book("L2-B1"));
    }
}
