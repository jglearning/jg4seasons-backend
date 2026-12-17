package com.jglearning.jg4seasons.wordtest.web.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** D-1 업로드 주소 요청 */
@Schema(name = "WordTestUploadRequest")
public record UploadRequest(
        @Schema(description = "회차 코드", example = "L2-B1-05")
        @NotBlank
        @Pattern(regexp = "^[A-Za-z0-9-]{1,10}$", message = "회차 코드 형식이 아니에요")
        String lessonCode,

        @Schema(description = "사진 형식. image/jpeg · image/png만(그 밖은 400 INVALID_IMAGE)", example = "image/jpeg")
        @NotBlank
        @Size(max = 100)
        String contentType,

        @Schema(
                description =
                        "올릴 사진 크기(바이트, 줄인 뒤). 필수(없으면 400 VALIDATION). 1~5,242,880(그 밖은 400 INVALID_IMAGE). 이 길이로 서명하므로 PUT 본문은 정확히"
                                + " 이 바이트 수여야 한다(다르면 저장소가 403)",
                example = "412345")
        @NotNull
        Long size) {}
