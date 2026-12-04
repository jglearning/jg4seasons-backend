package com.jglearning.jg4seasons.listening;

import com.jglearning.jg4seasons.auth.api.AcademyStudents;
import com.jglearning.jg4seasons.listening.api.ListeningDay;
import com.jglearning.jg4seasons.listening.api.ListeningUsage;
import com.jglearning.jg4seasons.listening.persistence.UsageDayStore;
import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
class UsageDayService implements ListeningUsage {

    private final UsageDayStore store;

    UsageDayService(UsageDayStore store) {
        this.store = store;
    }

    @Override
    public ListeningDay dayOf(AcademyStudents students, Instant from, Instant to) {
        if (!from.isBefore(to)) {
            throw new IllegalArgumentException("from은 to보다 앞이어야 한다: " + from + " ~ " + to);
        }
        if (students.isEmpty()) {
            return new ListeningDay(0, 0, 0);
        }
        UsageDayStore.Listened listened = store.listened(students.ids(), from, to);
        return new ListeningDay(
                listened.students(), listened.tracks(), store.completedLessons(students.ids(), from, to));
    }
}
