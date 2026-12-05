package com.jglearning.archfixture.teacher;

import com.jglearning.jg4seasons.auth.api.PreviewAccounts;
import com.jglearning.jg4seasons.clazz.api.ClassPreviews;

/** 위반: PreviewStudentService를 거치지 않고 미리보기 쓰기 api를 직접 불러 범위 확인을 건너뛴다. */
public class PreviewBypasser {
    private final ClassPreviews previews;
    private final PreviewAccounts accounts;

    public PreviewBypasser(ClassPreviews previews, PreviewAccounts accounts) {
        this.previews = previews;
        this.accounts = accounts;
    }

    public void attachAnyStudent(long academyId, long classId, long ownerId, long studentId) {
        previews.attach(academyId, classId, ownerId, studentId);
    }

    public long create(long academyId) {
        return accounts.create(academyId);
    }
}
