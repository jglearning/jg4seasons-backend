package com.jglearning.jg4seasons.academy.api;

/**
 * 학원 단어시험 설정 쓰기(#142, ADR 0052). settings의 {@code features.wordTest}와 {@code wordTest}({@code grading}·{@code classIds})만 바꾸고 다른
 * 열쇠(timezone·features.talk 등)는 그대로 둔다. 운영자·반 검사는 모른다 — 부르는 쪽(system)이 먼저 한다. 읽기는 {@link AcademyDirectory}.
 */
public interface AcademyWordTestSettings {

    /**
     * 호출한 트랜잭션 안에서만(MANDATORY), {@link AcademyDirectory#lockForAdminWrite} 뒤에 부른다(읽고 고쳐 쓰므로 잠금이 없으면 동시 쓰기 한쪽이 사라진다).
     * 쓸 반은 {@link WordTestClassScope.Only}만 받는다 — 학원 전체({@link WordTestClassScope.All})로 되돌리는 길은 없다. 반 id는 오름차순으로 저장한다.
     * grading·classIds는 null 불가(NullPointerException). 없는 학원·객체가 아닌 settings·features는 데이터 오류라 IllegalStateException
     */
    void replace(long academyId, boolean enabled, WordTestGrading grading, WordTestClassScope.Only classIds);
}
