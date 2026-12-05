package com.jglearning.jg4seasons.auth.token;

/** 새 refresh: 쿠키 값과 저장한 행 id(access JWT sid, ADR 0048). */
record IssuedRefresh(String value, long id) {

    @Override
    public String toString() {
        return "IssuedRefresh[id=" + id + "]"; // 값은 로그에 남기지 않는다
    }
}
