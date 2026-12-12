package com.jglearning.jg4seasons.teacher;

import com.jglearning.jg4seasons.auth.api.StudentAccount;
import com.jglearning.jg4seasons.auth.api.StudentRoster;
import com.jglearning.jg4seasons.clazz.api.TeacherClass;
import com.jglearning.jg4seasons.content.api.BookDirectory;
import com.jglearning.jg4seasons.content.api.BookSummary;
import com.jglearning.jg4seasons.content.api.LessonCatalog;
import com.jglearning.jg4seasons.content.api.LessonContent;
import com.jglearning.jg4seasons.content.api.LessonSummary;
import com.jglearning.jg4seasons.infra.web.error.ApiException;
import com.jglearning.jg4seasons.infra.web.error.CommonErrorCode;
import com.jglearning.jg4seasons.teacher.web.dto.MatrixResponse.MatrixClass;
import com.jglearning.jg4seasons.teacher.web.dto.MatrixResponse.MatrixLesson;
import com.jglearning.jg4seasons.teacher.web.dto.MatrixResponse.MatrixStudent;
import com.jglearning.jg4seasons.teacher.web.dto.TeacherClassLevel;
import com.jglearning.jg4seasons.teacher.web.dto.TeacherWordTestDetail;
import com.jglearning.jg4seasons.teacher.web.dto.TeacherWordTestItem;
import com.jglearning.jg4seasons.teacher.web.dto.TeacherWordTestList;
import com.jglearning.jg4seasons.teacher.web.dto.TeacherWordTestMatrix;
import com.jglearning.jg4seasons.teacher.web.dto.TeacherWordTestMatrix.WordTestMatrixSession;
import com.jglearning.jg4seasons.teacher.web.dto.TeacherWordTestMatrix.WordTestMatrixSummary;
import com.jglearning.jg4seasons.teacher.web.dto.TeacherWordTestStudent;
import com.jglearning.jg4seasons.teacher.web.dto.TeacherWordTestStudentRef;
import com.jglearning.jg4seasons.teacher.web.dto.TeacherWordTestSummary;
import com.jglearning.jg4seasons.wordtest.api.WordTestResults;
import com.jglearning.jg4seasons.wordtest.api.WordTestResults.Detail;
import com.jglearning.jg4seasons.wordtest.api.WordTestResults.Summary;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 교사 단어시험 결과 조회(D-5·D-6). 범위는 TeacherScope(관리자 학원 전체, 교사 담당 반), 결과는 wordtest 공개 api에 학생 묶음으로. 회차 열림·사용권은 보지 않는다(이미
 * 낸 결과 조회)
 */
@Service
@Transactional(readOnly = true)
public class TeacherWordTestService {

    private final TeacherScope scope;
    private final LessonCatalog catalog;
    private final WordTestResults results;
    private final BookDirectory books;

    TeacherWordTestService(TeacherScope scope, LessonCatalog catalog, WordTestResults results, BookDirectory books) {
        this.scope = scope;
        this.catalog = catalog;
        this.results = results;
        this.books = books;
    }

    /** 순서: 범위(401·404, 교사는 진행 중 반만) → 기능 켜짐(404 FEATURE_DISABLED) → 그 반 진도표의 회차(404) → 시험지(404) → 명단·마지막 시도 */
    public TeacherWordTestList list(long academyId, long actorId, long classId, String lessonCode, String section) {
        TeacherScope.ScopedClass scoped = scope.activeClassOf(academyId, actorId, classId);
        results.requireEnabled(academyId);
        TeacherClass clazz = scoped.clazz();
        LessonContent lesson = catalog.findByCode(lessonCode)
                .filter(content -> content.bookId() == clazz.bookId())
                .filter(content -> clazz.lessons().stream().anyMatch(row -> row.lessonId() == content.lessonId()))
                .orElseThrow(() -> new ApiException(CommonErrorCode.NOT_FOUND, "회차를 찾을 수 없어요"));
        if (!results.hasItems(lesson.lessonId(), section)) {
            throw new ApiException(CommonErrorCode.NOT_FOUND, "이 영역의 단어시험이 없어요");
        }
        StudentRoster roster = scope.roster(scoped);
        Map<Long, Summary> latest = results.latestOf(roster.students(), lesson.lessonId(), section);
        return new TeacherWordTestList(
                lesson.code(),
                roster.accounts().stream()
                        .map(account -> new TeacherWordTestStudent(
                                account.id(), account.name(), summary(latest.get(account.id()))))
                        .toList());
    }

    /**
     * 교사 단어시험 매트릭스(#140). 순서: 범위(401·404, 교사는 진행 중 담당 반만 — 칸 상세 D-6과 같은 반) → 기능 켜짐 → 허용 반(둘 다 404
     * FEATURE_DISABLED). 열·학생은 4.2와 같은 MatrixColumns·roster. 칸 = 열 회차 중 그 영역 제출이 있는 것(열림·문항 유무와 무관), 요약은 이미 읽은 마지막 시도에서 센다(쿼리 추가 없음)
     */
    public TeacherWordTestMatrix matrix(
            long academyId, long actorId, long classId, String section, Integer fromSeq, Integer toSeq) {
        TeacherScope.ScopedClass scoped = scope.activeClassOf(academyId, actorId, classId);
        results.requireClassEnabled(academyId, classId);
        TeacherClass clazz = scoped.clazz();
        Map<Long, LessonSummary> lessons = scope.lessonsOf(scoped);
        List<MatrixColumns.Column> columns = MatrixColumns.of(scoped, lessons, fromSeq, toSeq);
        List<Long> lessonIds =
                columns.stream().map(column -> column.lesson().lessonId()).toList();
        Set<Long> withTest = results.lessonsWithItems(lessonIds, section);
        StudentRoster roster = scope.roster(scoped);
        Map<Long, Map<Long, Summary>> latest = results.latestOf(roster.students(), lessonIds, section);

        List<WordTestMatrixSession> sessions = columns.stream()
                .map(column -> new WordTestMatrixSession(
                        column.lesson().seq(),
                        new MatrixLesson(
                                column.summary().code(),
                                column.summary().number(),
                                column.summary().title()),
                        column.lesson().scheduledDate(),
                        column.status(),
                        column.current(),
                        column.opened(),
                        withTest.contains(column.lesson().lessonId())))
                .toList();
        Map<String, Map<String, TeacherWordTestSummary>> cells = new LinkedHashMap<>();
        for (StudentAccount student : roster.accounts()) {
            Map<Long, Summary> mine = latest.getOrDefault(student.id(), Map.of());
            Map<String, TeacherWordTestSummary> row = new LinkedHashMap<>();
            for (MatrixColumns.Column column : columns) {
                Summary s = mine.get(column.lesson().lessonId());
                if (s != null) {
                    row.put(column.summary().code(), summary(s));
                }
            }
            cells.put(String.valueOf(student.id()), row);
        }
        WordTestMatrixSummary chips = columns.stream()
                .filter(MatrixColumns.Column::current)
                .filter(column -> withTest.contains(column.lesson().lessonId()))
                .findFirst()
                .map(column -> chips(roster.accounts(), latest, column.lesson().lessonId()))
                .orElse(null);
        BookSummary book = books.summaryOf(clazz.bookId());
        return new TeacherWordTestMatrix(
                new MatrixClass(
                        clazz.classId(),
                        clazz.name(),
                        new TeacherClassLevel(book.levelCode(), book.levelNameKo(), book.levelColorHex())),
                sessions,
                roster.accounts().stream()
                        .map(s -> new MatrixStudent(s.id(), s.name(), s.school(), s.grade()))
                        .toList(),
                cells,
                chips);
    }

    /** 오늘 회차의 명단 학생 마지막 시도에서: 낸 학생 수(상태 무관)·표시 대기(Summary.confirming) 학생 수 */
    private static WordTestMatrixSummary chips(
            List<StudentAccount> students, Map<Long, Map<Long, Summary>> latest, long lessonId) {
        int submitted = 0;
        int confirming = 0;
        for (StudentAccount student : students) {
            Summary s = latest.getOrDefault(student.id(), Map.of()).get(lessonId);
            if (s == null) {
                continue;
            }
            submitted++;
            if (s.confirming()) {
                confirming++;
            }
        }
        return new WordTestMatrixSummary(submitted, confirming);
    }

    /** 순서: 활성 교사·관리자(401) → 기능 켜짐(404 FEATURE_DISABLED) → 범위 안 학생의 제출(아니면 404) */
    public TeacherWordTestDetail detail(long academyId, long actorId, long submissionId) {
        StudentRoster roster = scope.studentsInScope(academyId, actorId);
        results.requireEnabled(academyId);
        Detail d = results.detailOf(roster.students(), submissionId)
                .orElseThrow(() -> new ApiException(CommonErrorCode.NOT_FOUND, "제출을 찾을 수 없어요"));
        // 제출은 이 명단 묶음 안에서만 찾았다 — 없으면 명단·묶음이 어긋난 버그
        StudentAccount student = roster.only(d.studentId())
                .orElseThrow(() -> new IllegalStateException("범위 학생의 계정이 없다: " + d.studentId()))
                .accounts()
                .get(0);
        return new TeacherWordTestDetail(
                d.id(),
                d.lessonCode(),
                d.section(),
                d.attemptNo(),
                d.status(),
                d.gradingMode(),
                d.score(),
                d.total(),
                d.submittedAt(),
                d.gradedAt(),
                d.items() == null
                        ? null
                        : d.items().stream()
                                .map(i -> new TeacherWordTestItem(
                                        i.no(), i.prompt(), i.written(), i.result(), i.answer()))
                                .toList(),
                new TeacherWordTestStudentRef(student.id(), student.name()),
                d.imageUrl(),
                d.markEditCount());
    }

    private static TeacherWordTestSummary summary(Summary s) {
        return s == null
                ? null
                : new TeacherWordTestSummary(
                        s.id(), s.status(), s.gradingMode(), s.score(), s.total(), s.attemptNo(), s.submittedAt());
    }
}
