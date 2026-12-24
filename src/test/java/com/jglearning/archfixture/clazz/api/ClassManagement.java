package com.jglearning.archfixture.clazz.api;

import java.util.List;

/** 예제용 반 관리 api(운영 clazz.api.ClassManagement의 순서 저장과 같은 이름). */
public interface ClassManagement {
    void reorder(long academyId, List<Long> classIds);

    void rename(long academyId, long classId, String name);
}
