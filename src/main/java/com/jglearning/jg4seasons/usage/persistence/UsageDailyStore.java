package com.jglearning.jg4seasons.usage.persistence;

import com.jglearning.jg4seasons.usage.DailyRows;
import com.jglearning.jg4seasons.usage.UsageCounts;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** usage_daily(V18). 학원 칸이 있는 표라 모든 쿼리에 academy_id 조건 */
@Component
public class UsageDailyStore implements DailyRows {

    private final JdbcTemplate jdbc;

    public UsageDailyStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Set<LocalDate> savedDates(long academyId, LocalDate from, LocalDate to) {
        return new HashSet<>(jdbc.queryForList(
                "select usage_date from usage_daily where academy_id = ? and usage_date between ? and ?",
                LocalDate.class,
                academyId,
                from,
                to));
    }

    /**
     * 일반 insert + 중복 키 예외. `on duplicate key update`는 Connector/J(CLIENT_FOUND_ROWS)에서 넣든 말든 1을 돌려줘 새로 넣었는지 알 수 없고, 값을 덮어쓰는
     * 형태로 바뀌기 쉽다. 저장한 값은 바꾸지 않는다
     */
    @Override
    public boolean insertIfAbsent(long academyId, LocalDate day, UsageCounts counts) {
        try {
            jdbc.update(
                    "insert into usage_daily (academy_id, usage_date, enrolled_students, listened_students,"
                            + " listened_tracks, completed_lessons) values (?, ?, ?, ?, ?, ?)",
                    academyId,
                    day,
                    counts.enrolledStudents(),
                    counts.listenedStudents(),
                    counts.listenedTracks(),
                    counts.completedLessons());
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    @Override
    public long dbUtcOffsetSeconds() {
        return Objects.requireNonNull(
                jdbc.queryForObject("select timestampdiff(second, utc_timestamp(), now())", Long.class));
    }
}
