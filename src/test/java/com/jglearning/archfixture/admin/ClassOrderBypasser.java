package com.jglearning.archfixture.admin;

import com.jglearning.archfixture.clazz.api.ClassManagement;
import java.util.List;
import java.util.function.BiConsumer;

/** 위반 둘(호출 + 메서드 참조): 학원 잠금·관리자 확인 없이 순서 저장을 직접 부른다. rename은 이 규칙의 대상이 아니다 */
public class ClassOrderBypasser {
    private final ClassManagement classes;

    public ClassOrderBypasser(ClassManagement classes) {
        this.classes = classes;
    }

    public void reorderWithoutLock(long academyId, List<Long> classIds) {
        classes.reorder(academyId, classIds);
    }

    public BiConsumer<Long, List<Long>> reorderLater() {
        return classes::reorder;
    }

    public void rename(long academyId, long classId) {
        classes.rename(academyId, classId, "가반");
    }
}
