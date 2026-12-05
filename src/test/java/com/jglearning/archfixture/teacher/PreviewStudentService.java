package com.jglearning.archfixture.teacher;

import com.jglearning.jg4seasons.auth.api.PreviewAccounts;
import com.jglearning.jg4seasons.clazz.api.ClassPreviews;

/** 정상: 범위 확인을 하는 PreviewStudentService만 미리보기 쓰기 api를 부른다. */
public class PreviewStudentService {
    private final ClassPreviews previews;
    private final PreviewAccounts accounts;

    public PreviewStudentService(ClassPreviews previews, PreviewAccounts accounts) {
        this.previews = previews;
        this.accounts = accounts;
    }

    public long ensure(long academyId, long classId, long ownerId) {
        previews.lockClass(academyId, classId);
        long created = accounts.create(academyId);
        previews.attach(academyId, classId, ownerId, created);
        return created;
    }
}
