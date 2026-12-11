package com.jglearning.jg4seasons.wordtest;

import com.jglearning.jg4seasons.academy.api.AcademyDirectory;
import com.jglearning.jg4seasons.academy.api.BookLicenses;
import com.jglearning.jg4seasons.clazz.api.ClassLesson;
import com.jglearning.jg4seasons.clazz.api.StudentClass;
import com.jglearning.jg4seasons.clazz.api.StudentClasses;
import com.jglearning.jg4seasons.content.api.LessonCatalog;
import com.jglearning.jg4seasons.content.api.LessonSummary;
import com.jglearning.jg4seasons.content.api.WordTestItems;
import com.jglearning.jg4seasons.wordtest.web.dto.WordTestLessonsResponse;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 단어시험 회차 목록(ADR 0052): 학생의 허용 반(허용 반 설정이 없으면 현재 반 전부) 진도표에서 열린 회차 중 문항이 하나라도 있는 회차. 순서는 반 id 순 → 진도표 순, 두 반에
 * 같은 회차가 있으면 처음 것 하나. 사용권이 학습을 막는 권의 반은 뺀다 — 회차를 열면 403이 될 회차를 목록에 두지 않는다. 오늘 = 학원 타임존 날짜
 */
@Service
@Transactional(readOnly = true)
public class WordTestLessonsService {

    private final WordTestAccess access;
    private final AcademyDirectory academies;
    private final StudentClasses studentClasses;
    private final BookLicenses licenses;
    private final LessonCatalog catalog;
    private final WordTestItems items;
    private final Clock clock;

    WordTestLessonsService(
            WordTestAccess access,
            AcademyDirectory academies,
            StudentClasses studentClasses,
            BookLicenses licenses,
            LessonCatalog catalog,
            WordTestItems items,
            Clock clock) {
        this.access = access;
        this.academies = academies;
        this.studentClasses = studentClasses;
        this.licenses = licenses;
        this.catalog = catalog;
        this.items = items;
        this.clock = clock;
    }

    public WordTestLessonsResponse lessons(long academyId, long studentId) {
        access.requireStudentEnabled(academyId, studentId);
        LocalDate today = LocalDate.now(clock.withZone(academies.zoneOf(academyId)));
        Map<Long, LessonSummary> summaries = new HashMap<>();
        Set<Long> ordered = new LinkedHashSet<>();
        Set<Long> books = new HashSet<>();
        List<StudentClass> classes = access.allowedClasses(academyId, studentId).stream()
                .sorted(Comparator.comparingLong(StudentClass::classId))
                .toList();
        for (StudentClass clazz : classes) {
            if (!licenses.statusOf(academyId, clazz.bookId(), today).allowsLearning()) {
                continue;
            }
            studentClasses.lessons(clazz, today).stream()
                    .filter(ClassLesson::open)
                    .sorted(Comparator.comparingInt(ClassLesson::seq))
                    .forEach(lesson -> ordered.add(lesson.lessonId()));
            if (books.add(clazz.bookId())) {
                catalog.lessonsOfBook(clazz.bookId()).forEach(s -> summaries.put(s.lessonId(), s));
            }
        }
        Set<Long> withItems = items.lessonsWithItems(ordered);
        return new WordTestLessonsResponse(ordered.stream()
                .filter(withItems::contains)
                .map(lessonId -> {
                    LessonSummary summary = summaries.get(lessonId);
                    if (summary == null) {
                        // 반 진도표 회차는 그 반 권의 회차다 — 없으면 진도표·콘텐츠가 어긋난 버그
                        throw new IllegalStateException("반 진도표의 회차가 권 회차 목록에 없다: lesson " + lessonId);
                    }
                    return new WordTestLessonsResponse.Item(summary.code(), summary.title());
                })
                .toList());
    }
}
