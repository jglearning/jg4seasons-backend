package com.jglearning.jg4seasons.auth;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import java.util.Locale;

/** user.role. DB·응답·JWT role 값은 소문자(student 등). */
public enum UserRole {
    STUDENT,
    TEACHER,
    ADMIN,
    SUPERADMIN,
    /** 교사·관리자 × 반 미리보기 학생(ADR 0047). 학생 API는 학생처럼, 교사·관리자 목록·집계(role = student)에서는 빠진다 */
    PREVIEW_STUDENT;

    /** 학생 API를 쓰는 역할(학생·미리보기 학생) */
    public boolean actsAsStudent() {
        return this == STUDENT || this == PREVIEW_STUDENT;
    }

    /** 응답 본문(/me·refresh·로그인)의 role 값. 미리보기 학생도 student — 화면은 student일 때만 학생 영역 */
    public String responseValue() {
        return actsAsStudent() ? STUDENT.value() : value();
    }

    /** DB 값(소문자) → 역할. 모르는 값이면 IllegalArgumentException */
    public static UserRole fromValue(String value) {
        for (UserRole role : values()) {
            if (role.value().equals(value)) {
                return role;
            }
        }
        throw new IllegalArgumentException("모르는 역할 값: " + value);
    }

    /** DB·응답·JWT에 쓰는 값 */
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }

    @Converter
    static class DbConverter implements AttributeConverter<UserRole, String> {

        @Override
        public String convertToDatabaseColumn(UserRole role) {
            return role == null ? null : role.value();
        }

        @Override
        public UserRole convertToEntityAttribute(String value) {
            return value == null ? null : UserRole.fromValue(value);
        }
    }
}
