package com.jglearning.jg4seasons.usage;

import com.jglearning.jg4seasons.auth.api.StudentAccounts;
import com.jglearning.jg4seasons.auth.api.StudentRoster;
import com.jglearning.jg4seasons.clazz.api.ActiveClassToday;
import com.jglearning.jg4seasons.clazz.api.ClassRoster;
import com.jglearning.jg4seasons.listening.api.ListeningDay;
import com.jglearning.jg4seasons.listening.api.ListeningUsage;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 학원 하루 사용량을 다른 모듈 api로 센다. 다른 모듈 표를 조인하지 않는다(뷰와 달리 — 뷰는 수집 계정용 예외, ADR 0041). 같은 데이터에서 뷰 usage_today와 같은 수를 낸다
 * (UsageDailyJobTest가 UsageFixtures로 확인).
 */
@Component
class ModuleUsageDayCounter implements UsageDayCounter {

    private final StudentAccounts accounts;
    private final ClassRoster classes;
    private final ListeningUsage listening;

    ModuleUsageDayCounter(StudentAccounts accounts, ClassRoster classes, ListeningUsage listening) {
        this.accounts = accounts;
        this.classes = classes;
        this.listening = listening;
    }

    @Override
    public UsageCounts count(long academyId, LocalDate day, boolean withEnrolled) {
        // 듣기·완료는 그 학원 학생 전부(퇴원·비활성 포함) — 그날 들은 뒤 퇴원한 학생도 그날 값에 남는다
        StudentRoster all = accounts.roster(academyId, accounts.studentIds(academyId));
        Instant from = day.atStartOfDay(UsageDailyJob.SEOUL).toInstant();
        Instant to = day.plusDays(1).atStartOfDay(UsageDailyJob.SEOUL).toInstant();
        ListeningDay heard = listening.dayOf(all.students(), from, to);
        Integer enrolled = withEnrolled ? enrolled(academyId, all, day) : null;
        return new UsageCounts(enrolled, heard.listenedStudents(), heard.listenedTracks(), heard.completedLessons());
    }

    /** 활성 학생 중 같은 학원의 진행 중인 반에 지금 속한 학생 수(뷰 usage_today와 같은 기준) */
    private int enrolled(long academyId, StudentRoster all, LocalDate day) {
        Set<Long> inActiveClass = new HashSet<>();
        for (ActiveClassToday clazz : classes.activeClassesToday(academyId, day)) {
            inActiveClass.addAll(clazz.studentIds());
        }
        return (int) all.activeOnly().students().ids().stream()
                .filter(inActiveClass::contains)
                .count();
    }
}
