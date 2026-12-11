package com.jglearning.jg4seasons.wordtest;

import com.jglearning.jg4seasons.academy.api.AcademyDirectory;
import com.jglearning.jg4seasons.clazz.api.StudentClass;
import com.jglearning.jg4seasons.clazz.api.StudentClasses;
import com.jglearning.jg4seasons.clazz.api.StudentLessonGate;
import com.jglearning.jg4seasons.content.api.LessonCatalog;
import com.jglearning.jg4seasons.content.api.LessonContent;
import com.jglearning.jg4seasons.infra.web.error.ApiException;
import com.jglearning.jg4seasons.infra.web.error.CommonErrorCode;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 학생 단어시험 API의 공통 앞부분 검사. 순서: 학원 활성(401) → 기능 켜짐(404 FEATURE_DISABLED) → 허용 반(404 FEATURE_DISABLED, ADR 0052) → 회차 있음(404
 * NOT_FOUND) → 열림(StudentLessonGate: 404·403 LICENSE_INACTIVE·423 LESSON_LOCKED). 학생·학원은 JWT에서만. 학생 경로는 모두
 * {@link #requireStudentEnabled} 또는 {@link #requireOpenLesson}을 거친다 — 교사 경로({@link #requireEnabled})는 허용 반을 보지 않는다
 */
@Component
class WordTestAccess {

    /** 열린 회차 */
    record LessonRef(long lessonId, String code) {}

    private final AcademyDirectory academies;
    private final LessonCatalog catalog;
    private final StudentLessonGate gate;
    private final StudentClasses studentClasses;

    WordTestAccess(
            AcademyDirectory academies, LessonCatalog catalog, StudentLessonGate gate, StudentClasses studentClasses) {
        this.academies = academies;
        this.catalog = catalog;
        this.gate = gate;
        this.studentClasses = studentClasses;
    }

    /** 학원 활성 → 기능 켜짐. 교사 경로(학원 단위)만 — 학생 경로는 {@link #requireStudentEnabled} */
    void requireEnabled(long academyId) {
        if (!academies.isActive(academyId)) {
            throw new ApiException(CommonErrorCode.UNAUTHORIZED);
        }
        if (!academies.wordTestEnabled(academyId)) {
            // 문구는 옮기기 전 title 그대로(화면은 detail ?? title)
            throw new ApiException(CommonErrorCode.FEATURE_DISABLED, "단어시험을 쓸 수 없는 학원이에요");
        }
    }

    /**
     * 학원 활성 → 기능 켜짐 → 허용 반. 허용 반이 있으면 학생의 현재 반(미리보기 반 포함) 중 하나라도 그 안에 있어야 한다 — 학생 단위(두 반 소속이면 어느 한 반으로 충분). 허용
     * 밖은 기능 꺼짐과 같은 응답(화면은 진입점을 숨긴다). 회차가 없는 학생 API(제출 조회·정답·표시)도 이것부터
     */
    void requireStudentEnabled(long academyId, long studentId) {
        requireEnabled(academyId);
        if (academies.wordTestClassIds(academyId).isPresent()
                && allowedClasses(academyId, studentId).isEmpty()) {
            throw new ApiException(CommonErrorCode.FEATURE_DISABLED, "단어시험을 쓸 수 없는 반이에요");
        }
    }

    /** 학생의 현재 반 중 단어시험을 쓸 수 있는 반(허용 반 설정이 없으면 전부). 학원 범위는 StudentClasses가 거른다 */
    List<StudentClass> allowedClasses(long academyId, long studentId) {
        Optional<Set<Long>> classIds = academies.wordTestClassIds(academyId);
        List<StudentClass> classes = studentClasses.currentClasses(academyId, studentId);
        return classIds.map(ids ->
                        classes.stream().filter(c -> ids.contains(c.classId())).toList())
                .orElse(classes);
    }

    LessonRef requireOpenLesson(long academyId, long studentId, String lessonCode) {
        requireStudentEnabled(academyId, studentId);
        LessonContent lesson = catalog.findByCode(lessonCode)
                .orElseThrow(() -> new ApiException(CommonErrorCode.NOT_FOUND, "회차를 찾을 수 없어요"));
        gate.requireOpen(academyId, studentId, lesson.bookId(), lesson.lessonId());
        return new LessonRef(lesson.lessonId(), lesson.code());
    }
}
