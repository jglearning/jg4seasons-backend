package com.jglearning.jg4seasons.auth;

import com.jglearning.jg4seasons.auth.api.PreviewSessions;
import com.jglearning.jg4seasons.auth.token.AuthCookies;
import com.jglearning.jg4seasons.auth.token.RefreshTokenService;
import com.jglearning.jg4seasons.auth.token.TokenIssuer;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(propagation = Propagation.MANDATORY)
class PreviewSessionService implements PreviewSessions {

    private static final Logger log = LoggerFactory.getLogger(PreviewSessionService.class);

    private final UserRepository users;
    private final RefreshTokenService refreshTokens;
    private final TokenIssuer tokenIssuer;
    private final AuthCookies cookies;

    PreviewSessionService(
            UserRepository users, RefreshTokenService refreshTokens, TokenIssuer tokenIssuer, AuthCookies cookies) {
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.tokenIssuer = tokenIssuer;
        this.cookies = cookies;
    }

    @Override
    public List<ResponseCookie> open(
            long academyId, long previewStudentId, long staffId, Long staffSessionId, String userAgent) {
        users.findByAcademyIdAndId(academyId, previewStudentId)
                .filter(User::isActive)
                .filter(user -> user.getRole() == UserRole.PREVIEW_STUDENT)
                .orElseThrow(() -> new IllegalStateException("그 학원의 활성 미리보기 학생이 아니다: " + previewStudentId));
        if (staffSessionId == null) {
            // 배포 전에 발급한 access(sid 없음, 최대 30분). 덮어쓴 교사 refresh는 만료까지 남는다(ADR 0048)
            log.info("preview enter without sid staffId={}", staffId);
        } else {
            refreshTokens.revokeSession(staffId, staffSessionId);
        }
        return cookies.issue(tokenIssuer.issue(previewStudentId, UserRole.PREVIEW_STUDENT, academyId, userAgent));
    }
}
