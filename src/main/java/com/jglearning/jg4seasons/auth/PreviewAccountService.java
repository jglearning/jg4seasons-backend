package com.jglearning.jg4seasons.auth;

import com.jglearning.jg4seasons.auth.api.PreviewAccounts;
import com.jglearning.jg4seasons.auth.token.RefreshTokenService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class PreviewAccountService implements PreviewAccounts {

    private final UserRepository users;
    private final RefreshTokenService refreshTokens;

    PreviewAccountService(UserRepository users, RefreshTokenService refreshTokens) {
        this.users = users;
        this.refreshTokens = refreshTokens;
    }

    @Override
    public long create(long academyId) {
        return users.save(User.previewStudent(academyId)).getId();
    }

    @Override
    public void retire(long academyId, long studentId) {
        User user = users.findByAcademyIdAndIdForUpdate(academyId, studentId)
                .filter(found -> found.getRole() == UserRole.PREVIEW_STUDENT)
                .orElseThrow(() -> new IllegalStateException("그 학원의 미리보기 학생이 아니다: " + studentId));
        user.changeStatus(UserStatus.INACTIVE);
        refreshTokens.killAllOf(studentId); // 마지막에(영속성 컨텍스트를 비운다)
    }
}
