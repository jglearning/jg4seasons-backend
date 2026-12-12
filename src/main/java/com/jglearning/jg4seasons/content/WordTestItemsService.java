package com.jglearning.jg4seasons.content;

import com.jglearning.jg4seasons.content.api.WordTestItem;
import com.jglearning.jg4seasons.content.api.WordTestItems;
import com.jglearning.jg4seasons.content.persistence.WordTestItemStore;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
class WordTestItemsService implements WordTestItems {

    private final WordTestItemStore store;

    WordTestItemsService(WordTestItemStore store) {
        this.store = store;
    }

    @Override
    public List<WordTestItem> of(long lessonId, String section) {
        return store.items(lessonId, section, false);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<WordTestItem> ofLocked(long lessonId, String section) {
        return store.items(lessonId, section, true);
    }

    @Override
    public int count(long lessonId, String section) {
        return store.count(lessonId, section);
    }

    @Override
    public Set<Long> lessonsWithItems(Collection<Long> lessonIds) {
        return lessonIds.isEmpty() ? Set.of() : store.lessonsWithItems(lessonIds);
    }

    @Override
    public Set<Long> lessonsWithItems(Collection<Long> lessonIds, String section) {
        return lessonIds.isEmpty() ? Set.of() : store.lessonsWithItems(lessonIds, section);
    }
}
