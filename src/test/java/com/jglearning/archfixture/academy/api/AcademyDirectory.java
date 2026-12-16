package com.jglearning.archfixture.academy.api;

/** 예제용 학원 잠금(운영 academy.api.AcademyDirectory.lockForAdminWrite와 같은 이름). */
public interface AcademyDirectory {
    void lockForAdminWrite(long academyId);
}
