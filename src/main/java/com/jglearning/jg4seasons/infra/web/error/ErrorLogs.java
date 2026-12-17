package com.jglearning.jg4seasons.infra.web.error;

import com.jglearning.jg4seasons.infra.web.requestid.RequestIds;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 오류 응답 로그. 4xx는 code·메서드·경로·요청 ID·예외 종류만 남긴다 — 예외 메시지에는 입력값(개인 코드 등)이 섞일 수 있어 쓰지 않는다. 칸을 아는
 * VALIDATION은 칸 이름도 남긴다({@link #validationError}). 401·404는 흔해서 INFO, 그 밖의 4xx는 WARN, 5xx는 ERROR + 스택.
 */
public final class ErrorLogs {

    private static final Logger log = LoggerFactory.getLogger(ErrorLogs.class);

    private static final Pattern INDEX = Pattern.compile("\\[\\d+]");

    private ErrorLogs() {}

    /** ERROR 디스패치(/error)면 원래 요청 경로 */
    static String path(HttpServletRequest request) {
        return request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI) instanceof String original
                ? original
                : request.getRequestURI();
    }

    public static void clientError(ErrorCode errorCode, HttpServletRequest request, Throwable ex) {
        int status = errorCode.status().value();
        String type = ex != null ? ex.getClass().getSimpleName() : "-";
        if (status == 401 || status == 404) {
            log.info(
                    "{} {} {} requestId={} exception={}",
                    errorCode.code(),
                    request.getMethod(),
                    path(request),
                    RequestIds.current(request),
                    type);
        } else {
            log.warn(
                    "{} {} {} requestId={} exception={}",
                    errorCode.code(),
                    request.getMethod(),
                    path(request),
                    RequestIds.current(request),
                    type);
        }
    }

    /**
     * 400 VALIDATION. fields는 우리 코드가 정한 칸 이름만 넘긴다 — 명세에 없는 칸의 이름은 보낸 사람이 적은 글자라 입력값과 같다. 목록 순번은 빼고 같은 칸은 한 번만
     */
    static void validationError(HttpServletRequest request, Throwable ex, List<String> fields) {
        String names = fields.stream()
                .map(field -> INDEX.matcher(field).replaceAll("[]"))
                .distinct()
                .sorted()
                .collect(Collectors.joining(","));
        log.warn(
                "{} {} {} requestId={} exception={} fields={}",
                CommonErrorCode.VALIDATION.code(),
                request.getMethod(),
                path(request),
                RequestIds.current(request),
                ex.getClass().getSimpleName(),
                names.isEmpty() ? "-" : names);
    }

    public static void serverError(ErrorCode errorCode, HttpServletRequest request, Throwable ex) {
        log.error(
                "{} {} {} requestId={}",
                errorCode.code(),
                request.getMethod(),
                path(request),
                RequestIds.current(request),
                ex);
    }
}
