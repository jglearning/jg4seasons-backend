package com.jglearning.jg4seasons.admin.web.dto;

import static org.assertj.core.api.Assertions.assertThat;

import com.jglearning.jg4seasons.admin.web.dto.StudentCreateRequest.StudentCreateItem;
import com.jglearning.jg4seasons.auth.api.IssuedCode;
import com.jglearning.jg4seasons.auth.api.PersonalCodeCard;
import com.jglearning.jg4seasons.auth.web.dto.StudentLoginRequest;
import com.jglearning.jg4seasons.teacher.web.dto.PersonalCodeRegenerateRequest;
import com.jglearning.jg4seasons.teacher.web.dto.TeacherPersonalCodeCardsResponse.TeacherPersonalCodeCardItem;
import org.junit.jupiter.api.Test;

/** 지정 개인 코드 칸(ADR 0050): 빈 문자열 = 지정 안 함을 요청 타입 한 층에서. 접근자가 늘 정리된 값을 줘 "" 가 auth까지 가지 않는다 */
class PersonalCodeFieldTest {

    @Test
    void 빈_문자열은_접근자에서_null() {
        assertThat(new StudentCreateItem("가", null, null, "").personalCode()).isNull();
        assertThat(new PersonalCodeRegenerateRequest("").personalCode()).isNull();
    }

    @Test
    void 문자열로_바꿔도_평문_번호가_없다() {
        assertThat(new StudentCreateItem("가", null, null, "0423").toString()).doesNotContain("0423");
        assertThat(new PersonalCodeRegenerateRequest("0423").toString()).doesNotContain("0423");
        assertThat(new StudentLoginRequest("G7KM2XP4", "0423").toString())
                .doesNotContain("0423")
                .contains("G7KM2XP4");
    }

    @Test
    void 평문을_싣는_응답도_문자열로_바꾸면_번호가_없다() {
        // 응답 객체가 로그·예외 메시지에 찍혀도 평문이 남지 않게(ADR 0054 — 다시 보기로 평문이 나가는 곳이 늘었다)
        assertThat(new PersonalCodeItem(7L, "가", "0423").toString()).doesNotContain("0423");
        assertThat(new PersonalCodeCardItem(7L, "가", "0423").toString())
                .doesNotContain("0423")
                .contains("7");
        assertThat(new TeacherPersonalCodeCardItem(7L, "가", "0423").toString()).doesNotContain("0423");
        assertThat(new PersonalCodeCard(7L, "가", "0423").toString()).doesNotContain("0423");
        assertThat(new IssuedCode(7L, "가", "0423").toString()).doesNotContain("0423");
    }

    @Test
    void 지정한_번호와_없음은_그대로() {
        assertThat(new StudentCreateItem("가", null, null, "0423").personalCode())
                .isEqualTo("0423");
        assertThat(new StudentCreateItem("가", null, null, null).personalCode()).isNull();
        assertThat(new PersonalCodeRegenerateRequest("0423").personalCode()).isEqualTo("0423");
    }
}
