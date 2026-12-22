package com.jglearning.jg4seasons.content.web;

import com.jglearning.jg4seasons.content.api.BookDirectory;
import com.jglearning.jg4seasons.content.web.dto.BookLessonListResponse;
import com.jglearning.jg4seasons.infra.web.error.ApiException;
import com.jglearning.jg4seasons.infra.web.error.CommonErrorCode;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.annotation.security.RolesAllowed;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 6 콘텐츠 조회(읽기 전용). 콘텐츠는 학원과 무관한 한 벌이라 학원 범위·사용권을 보지 않는다(ADR 0031 결정 1 — 사용권이 막는 것은 학생 학습·음원과 교사의 편집·새 반 만들기). 교사·관리자만 —
 * 역할만 확인하고 교직원 상태는 다시 읽지 않는다(학원 데이터가 없는 교재 목차).
 */
@RestController
@RequestMapping("/api/v1/content/books")
@RolesAllowed("TEACHER")
public class BookLessonsController {

    private final BookDirectory books;

    BookLessonsController(BookDirectory books) {
        this.books = books;
    }

    @Operation(
            summary = "권의 회차 목록",
            description = "권의 회차 전부, 번호 순(블랙 28, 그 밖 24). number는 권 안 진도표 순서(보충 회차 포함)로 반 생성의 startLessonNumber에"
                    + " 그대로 보내는 값 — 보충 회차가 있는 권은 교재의 회차 번호와 다르다. 사용권과 무관하게 준다(새 반 만들기는 반 생성이 403으로 막음)."
                    + " 권 코드는 대소문자를 구분하지 않는다. 없는 권은 404 NOT_FOUND. 교사·관리자만(학생·운영자 403)")
    @GetMapping("/{bookCode}/lessons")
    public BookLessonListResponse bookLessons(@PathVariable String bookCode) {
        return books.findLessonSummaries(bookCode)
                .map(BookLessonListResponse::of)
                .orElseThrow(() -> new ApiException(CommonErrorCode.NOT_FOUND, "권을 찾을 수 없어요"));
    }
}
