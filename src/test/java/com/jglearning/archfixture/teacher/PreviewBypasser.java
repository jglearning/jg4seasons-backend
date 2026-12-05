package com.jglearning.archfixture.teacher;

import com.jglearning.jg4seasons.auth.api.PreviewAccounts;
import com.jglearning.jg4seasons.auth.api.PreviewSessions;
import com.jglearning.jg4seasons.clazz.api.ClassPreviews;

/** 위반: PreviewStudentService를 거치지 않고 미리보기 쓰기 api를 직접 불러 범위 확인을 건너뛴다. */
public class PreviewBypasser {
    private final ClassPreviews previews;
    private final PreviewAccounts accounts;
    private final PreviewSessions sessions;

    public PreviewBypasser(ClassPreviews previews, PreviewAccounts accounts, PreviewSessions sessions) {
        this.previews = previews;
        this.accounts = accounts;
        this.sessions = sessions;
    }

    public void attachAnyStudent(long academyId, long classId, long ownerId, long studentId) {
        previews.attach(academyId, classId, ownerId, studentId);
    }

    public long create(long academyId) {
        return accounts.create(academyId);
    }

    /** 범위 확인 없이 아무 학생 id로 쿠키를 만든다 */
    public Object openAny(long academyId, long studentId, long staffId) {
        return sessions.open(academyId, studentId, staffId, null, null);
    }
}
