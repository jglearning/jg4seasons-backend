package com.jglearning.jg4seasons.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** 학생 상태는 퇴원 칸과 함께 조건부 UPDATE로만 바뀐다(ADR 0057). 엔티티의 changeStatus는 학생에게 쓰지 못한다 */
class UserStatusGuardTest {

    @Test
    void 학생에게_changeStatus를_부르면_예외() {
        User student = User.student(1, "가학생", null, null);

        assertThatThrownBy(() -> student.changeStatus(UserStatus.INACTIVE)).isInstanceOf(IllegalStateException.class);
        assertThat(student.isActive()).isTrue();
    }

    @Test
    void 직원과_미리보기_학생은_changeStatus로_바꾼다() {
        User teacher = User.staff(1, "가교사", UserRole.TEACHER);
        User preview = User.previewStudent(1);

        teacher.changeStatus(UserStatus.INACTIVE);
        preview.changeStatus(UserStatus.INACTIVE);

        assertThat(teacher.isActive()).isFalse();
        assertThat(preview.isActive()).isFalse();
    }
}
