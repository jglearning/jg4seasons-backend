package com.jglearning.jg4seasons.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class UserRoleTest {

    @Test
    void DB_값을_역할로_바꾼다() {
        assertThat(UserRole.fromValue("teacher")).isEqualTo(UserRole.TEACHER);
    }

    @Test
    void 미리보기_학생은_학생처럼_움직이고_응답에는_student() {
        assertThat(UserRole.fromValue("preview_student")).isEqualTo(UserRole.PREVIEW_STUDENT);
        assertThat(UserRole.PREVIEW_STUDENT.actsAsStudent()).isTrue();
        assertThat(UserRole.STUDENT.actsAsStudent()).isTrue();
        assertThat(UserRole.TEACHER.actsAsStudent()).isFalse();
        assertThat(UserRole.PREVIEW_STUDENT.responseValue()).isEqualTo("student");
        assertThat(UserRole.ADMIN.responseValue()).isEqualTo("admin");
    }

    @Test
    void 미리보기_학생_refresh는_2시간() {
        assertThat(com.jglearning.jg4seasons.auth.token.SessionTtl.refreshFor(UserRole.PREVIEW_STUDENT))
                .isEqualTo(java.time.Duration.ofHours(2));
    }

    @Test
    void 모르는_값이나_대문자는_거부한다() {
        assertThatThrownBy(() -> UserRole.fromValue("owner")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> UserRole.fromValue("TEACHER")).isInstanceOf(IllegalArgumentException.class);
    }
}
