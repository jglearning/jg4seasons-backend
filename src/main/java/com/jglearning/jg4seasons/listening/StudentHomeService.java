package com.jglearning.jg4seasons.listening;

import com.jglearning.jg4seasons.academy.api.AcademyDirectory;
import com.jglearning.jg4seasons.academy.api.BookLicenses;
import com.jglearning.jg4seasons.academy.api.LicenseStatus;
import com.jglearning.jg4seasons.clazz.api.ClassLesson;
import com.jglearning.jg4seasons.clazz.api.StudentClass;
import com.jglearning.jg4seasons.clazz.api.StudentClasses;
import com.jglearning.jg4seasons.content.api.BookDirectory;
import com.jglearning.jg4seasons.content.api.BookSummary;
import com.jglearning.jg4seasons.content.api.LessonCatalog;
import com.jglearning.jg4seasons.content.api.LessonContent;
import com.jglearning.jg4seasons.content.api.LessonSummary;
import com.jglearning.jg4seasons.infra.web.error.ApiException;
import com.jglearning.jg4seasons.infra.web.error.CommonErrorCode;
import com.jglearning.jg4seasons.listening.api.LessonBoard;
import com.jglearning.jg4seasons.listening.api.LessonBoard.Board;
import com.jglearning.jg4seasons.listening.api.LessonBoard.Entry;
import com.jglearning.jg4seasons.listening.api.LessonProgressStatus;
import com.jglearning.jg4seasons.listening.persistence.ProgressStore;
import com.jglearning.jg4seasons.listening.persistence.ProgressStore.LessonProgressRow;
import com.jglearning.jg4seasons.listening.web.dto.ClassLessonsResponse;
import com.jglearning.jg4seasons.listening.web.dto.LessonProgressView;
import com.jglearning.jg4seasons.listening.web.dto.StudentClassInfo;
import com.jglearning.jg4seasons.listening.web.dto.StudentHomeResponse;
import com.jglearning.jg4seasons.words.api.WordStudies;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 2.1 학생 홈. 학생·학원은 JWT에서만. 반 진도표(clazz) + 권의 회차(content) + 진도(listening 집계)를 모아 LessonBoard로 상태를 정한다. 오늘 = 학원 타임존 날짜.
 * 진도 집계는 학생이 그 학원 반 소속임을 확인한 뒤에만 읽는다(academy_id 없는 테이블).
 */
@Service
@Transactional(readOnly = true)
public class StudentHomeService {

    private static final Logger log = LoggerFactory.getLogger(StudentHomeService.class);

    private final AcademyDirectory academies;
    private final StudentClasses studentClasses;
    private final BookDirectory books;
    private final LessonCatalog catalog;
    private final ProgressStore progress;
    private final WordStudies wordStudies;
    private final BookLicenses licenses;
    private final Clock clock;

    StudentHomeService(
            AcademyDirectory academies,
            StudentClasses studentClasses,
            BookDirectory books,
            LessonCatalog catalog,
            ProgressStore progress,
            WordStudies wordStudies,
            BookLicenses licenses,
            Clock clock) {
        this.academies = academies;
        this.studentClasses = studentClasses;
        this.books = books;
        this.catalog = catalog;
        this.progress = progress;
        this.wordStudies = wordStudies;
        this.licenses = licenses;
        this.clock = clock;
    }

    /** 한 반의 회차판: 반·권·권의 사용 상태·권의 회차·진도·판정 결과 */
    record ClassBoard(
            long studentId,
            StudentClass clazz,
            BookSummary book,
            LicenseStatus license,
            Map<Long, LessonSummary> lessons,
            Map<Long, LessonProgressRow> progress,
            Board board) {}

    public StudentHomeResponse home(long academyId, long studentId) {
        List<StudentClass> classes = currentClasses(academyId, studentId);
        ClassBoard board = board(studentId, classes.get(0), academyId);
        long studentClassId = board.clazz().classId();

        StudentHomeResponse.Today today = null;
        StudentHomeResponse.Words words = null;
        if (board.board().today().isPresent()) {
            ClassLesson lesson = board.board().today().get();
            LessonSummary summary = board.lessons().get(lesson.lessonId());
            LessonContent content = catalog.findByCode(summary.code()) // 오늘 회차만 내용을 읽는다(지문 제목·단어 수)
                    .orElseThrow(() -> new IllegalStateException("회차가 없다: " + summary.code()));
            if (content.passages().isEmpty()) {
                // 콘텐츠 import 전·누락. 홈 전체를 막지 않고 빈 지문 목록으로 보여 준다(리뷰 9 b)
                log.warn("오늘 회차에 지문이 없다: class {} lesson {}", board.clazz().classId(), summary.code());
            }
            today = today(board, lesson, summary, content);
            words = new StudentHomeResponse.Words(
                    summary.code(), content.wordTotal(), wordStudies.memKnown(studentId, summary.lessonId()));
        }
        StudentHomeResponse.Next next = board.board()
                .next()
                .map(lesson -> new StudentHomeResponse.Next(
                        lesson.seq(),
                        lesson.scheduledDate(),
                        ref(board.lessons().get(lesson.lessonId()))))
                .orElse(null);
        List<StudentHomeResponse.Overdue> overdue = board.board().overdue().stream()
                .map(entry -> new StudentHomeResponse.Overdue(
                        entry.lesson().seq(),
                        entry.lesson().scheduledDate(),
                        ref(board.lessons().get(entry.lesson().lessonId())),
                        entry.overdueKind().value(),
                        progressView(board, entry.lesson().lessonId())))
                .toList();
        return new StudentHomeResponse(
                classInfo(board),
                today,
                overdue,
                words,
                next,
                new StudentHomeResponse.Stats(
                        board.board().completedCount(),
                        overdue.size(),
                        board.board().entries().size()),
                classes.stream()
                        .filter(other -> other.classId() != studentClassId)
                        .map(other -> new StudentHomeResponse.OtherClass(other.classId(), other.name()))
                        .toList());
    }

    /** 2.2 회차 목록: classId는 학생이 지금 소속된 active 반이어야 한다(결정 F — 홈의 otherClasses로 넘어갈 수 있게). 아니면 404 */
    public ClassLessonsResponse lessons(long academyId, long studentId, long classId) {
        StudentClass clazz = currentClasses(academyId, studentId).stream()
                .filter(candidate -> candidate.classId() == classId)
                .findFirst()
                .orElseThrow(() -> new ApiException(CommonErrorCode.NOT_FOUND, "반을 찾을 수 없어요"));
        ClassBoard board = board(studentId, clazz, academyId);
        Map<Integer, List<Entry>> byModule = board.board().entries().stream()
                .collect(Collectors.groupingBy(
                        entry -> board.lessons().get(entry.lesson().lessonId()).module(),
                        TreeMap::new,
                        Collectors.toList()));
        List<ClassLessonsResponse.Group> groups = byModule.entrySet().stream()
                .map(group -> group(board, group.getKey(), group.getValue()))
                .toList();
        return new ClassLessonsResponse(classInfo(board), groups);
    }

    private ClassLessonsResponse.Group group(ClassBoard board, int module, List<Entry> entries) {
        LocalDate from = entries.stream()
                .map(entry -> entry.lesson().scheduledDate())
                .min(LocalDate::compareTo)
                .orElseThrow();
        LocalDate to = entries.stream()
                .map(entry -> entry.lesson().scheduledDate())
                .max(LocalDate::compareTo)
                .orElseThrow();
        LessonSummary first = board.lessons().get(entries.get(0).lesson().lessonId());
        return new ClassLessonsResponse.Group(
                module,
                groupLabel(board.book(), first),
                new ClassLessonsResponse.Range(from, to),
                entries.stream()
                        .map(entry -> {
                            LessonSummary summary =
                                    board.lessons().get(entry.lesson().lessonId());
                            return new ClassLessonsResponse.Lesson(
                                    summary.code(),
                                    summary.number(),
                                    summary.title(),
                                    summary.type(),
                                    entry.lesson().scheduledDate(),
                                    entry.state().value(),
                                    progressView(board, summary.lessonId()));
                        })
                        .toList());
    }

    /** 학원 활성 확인 뒤 현재 소속 active 반(id 순). 없으면 404 */
    List<StudentClass> currentClasses(long academyId, long studentId) {
        if (!academies.isActive(academyId)) {
            throw new ApiException(CommonErrorCode.UNAUTHORIZED);
        }
        List<StudentClass> classes = studentClasses.currentClasses(academyId, studentId);
        if (classes.isEmpty()) {
            throw new ApiException(CommonErrorCode.NOT_FOUND, "반을 찾을 수 없어요");
        }
        return classes;
    }

    ClassBoard board(long studentId, StudentClass clazz, long academyId) {
        LocalDate today = LocalDate.now(clock.withZone(academies.zoneOf(academyId)));
        List<ClassLesson> classLessons = studentClasses.lessons(clazz, today);
        if (classLessons.isEmpty()) {
            // 반을 만들면 진도표가 실체화된다(ADR-09). 비었으면 빈 화면 200이 아니라 데이터 오류
            throw new IllegalStateException("반 진도표가 비어 있다: class " + clazz.classId());
        }
        Map<Long, LessonSummary> lessons = catalog.lessonsOfBook(clazz.bookId()).stream()
                .collect(Collectors.toMap(LessonSummary::lessonId, Function.identity()));
        for (ClassLesson lesson : classLessons) {
            if (!lessons.containsKey(lesson.lessonId())) {
                throw new IllegalStateException("진도표 회차가 반의 권에 없다: class " + clazz.classId() + " lesson "
                        + lesson.lessonId() + " book " + clazz.bookId());
            }
        }
        // 진도표는 시작 회차부터 권의 끝 회차까지(ADR 0058). 진도표에 있는 가장 앞 회차를 시작으로 보고, 그 뒤가 빠짐없이 있는지 본다
        int firstNumber = classLessons.stream()
                .mapToInt(lesson -> lessons.get(lesson.lessonId()).number())
                .min()
                .orElseThrow();
        long expected = lessons.values().stream()
                .filter(lesson -> lesson.number() >= firstNumber)
                .count();
        if (classLessons.size() != expected) {
            log.warn(
                    "진도표 회차 수가 권의 회차 수와 다르다: class {} 진도표 {} 권 {} 첫 회차 {} 기대 {}",
                    clazz.classId(),
                    classLessons.size(),
                    lessons.size(),
                    firstNumber,
                    expected);
        }
        Map<Long, LessonProgressRow> rows = progress.lessonProgress(
                studentId, classLessons.stream().map(ClassLesson::lessonId).toList());
        Map<Long, LessonProgressStatus> statuses = rows.entrySet().stream()
                .collect(Collectors.toMap(
                        Map.Entry::getKey, row -> row.getValue().status()));
        return new ClassBoard(
                studentId,
                clazz,
                books.summaryOf(clazz.bookId()),
                licenses.statusOf(academyId, clazz.bookId(), today),
                lessons,
                rows,
                LessonBoard.evaluate(classLessons, statuses, today));
    }

    StudentClassInfo classInfo(ClassBoard board) {
        BookSummary book = board.book();
        return new StudentClassInfo(
                board.clazz().classId(),
                board.clazz().name(),
                new StudentClassInfo.Level(book.levelCode(), book.levelNameKo(), book.levelColorHex()),
                new StudentClassInfo.Book(book.bookCode(), book.season(), book.label()),
                board.license().value());
    }

    /** 기록이 없으면 not_started·0·지문 수. 집계의 지문 수가 실제와 다르면 실제 수(2.3과 같음) */
    LessonProgressView progressView(ClassBoard board, long lessonId) {
        LessonSummary lesson = board.lessons().get(lessonId);
        int total = lesson.passageCount();
        LessonProgressRow row = board.progress().get(lessonId);
        if (row == null) {
            return new LessonProgressView(LessonProgressStatus.NOT_STARTED.value(), 0, total);
        }
        if (row.passagesTotal() != total) {
            log.warn(
                    "회차 집계의 지문 수가 실제와 다르다: student {} lesson {} 집계 {} 실제 {}",
                    board.studentId(),
                    lesson.code(),
                    row.passagesTotal(),
                    total);
        }
        return new LessonProgressView(row.status().value(), Math.min(row.passagesDone(), total), total);
    }

    static String groupLabel(BookSummary book, LessonSummary lesson) {
        return book.season() + " " + lesson.module();
    }

    private StudentHomeResponse.Today today(
            ClassBoard board, ClassLesson lesson, LessonSummary summary, LessonContent content) {
        return new StudentHomeResponse.Today(
                lesson.seq(),
                lesson.scheduledDate(),
                groupLabel(board.book(), summary),
                new StudentHomeResponse.TodayLesson(
                        summary.code(),
                        summary.number(),
                        summary.title(),
                        summary.type(),
                        content.passages().stream()
                                .map(passage -> new StudentHomeResponse.PassageTitle(passage.no(), passage.title()))
                                .toList()),
                progressView(board, lesson.lessonId()));
    }

    private static StudentHomeResponse.LessonRef ref(LessonSummary lesson) {
        return new StudentHomeResponse.LessonRef(lesson.code(), lesson.title());
    }
}
