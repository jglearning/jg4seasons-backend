package com.jglearning.jg4seasons.content.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Optional;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * 단어시험 hint 모양(ADR 0053): 영역마다 허용하는 모양과 판정이 쓰는 인쇄된 첫 글자. 예시는 가짜 값.
 */
class WordTestHintsTest {

    @ParameterizedTest(name = "[{index}] {0} hint \"{1}\" 정답 {2} → 통과")
    @CsvSource(
            delimiter = ';',
            nullValues = "-",
            value = {
                // A: 없음 · 품사 한 글자
                "A;-;푸른돌",
                "A;명;푸른돌",
                "A;동;푸르게 하다",
                "A;형;푸른",
                "A;부;푸르게",
                "A;전;~ 위에",
                "A;접;그러나",
                "A;대;그것",
                "A;감;아이고",
                // B: 없음 · 영문 한 글자(정답 첫 글자, 대소문자 무시) · 숙어 꼴
                "B;-;apple",
                "B;a;apple",
                "B;A;apple",
                "B;a;Apple",
                "B;j… t…;jump to",
                "B;p… A t… B;pass A to B",
                "B;b… a a…;bring a apple",
                "B;t… one's a…;take one's apple",
                "B;d… oneself;dress oneself",
                "B;k… -ing;keep running",
                "B;k… ~ing;keep running",
                // C: 없음
                "C;-;apple",
                // D: x (뜻 · 품사), x는 정답 첫 글자
                "D;a (사과들 · 명);apples",
                "D;A (사과들 · 명);apples",
                "D;a (사과들 · 명);Apples",
                "D;p (푸르게 · 부);plainly",
                "D;b (푸른 돌 같은 · 형);bluish",
            })
    void 허용하는_모양(String section, String hint, String answer) {
        assertThat(WordTestHints.problem(section, hint, answer)).isEmpty();
    }

    @ParameterizedTest(name = "[{index}] {0} hint \"{1}\" 정답 {2} → 거부")
    @CsvSource(
            delimiter = ';',
            nullValues = "-",
            value = {
                // A: 품사 목록 밖, 영문 글자, 두 글자
                "A;a;푸른돌",
                "A;수;푸른돌",
                "A;명사;푸른돌",
                "A;'명 ';푸른돌",
                // B: 첫 글자 어긋남, ASCII 말줄임, 자리표시 아닌 토큰, x… 토큰 없음, 한글 한 글자, 한 낱말 정답에 숙어 꼴
                "B;b;apple",
                "B;1;apple",
                "B;사;apple",
                "B;j... t...;jump to",
                "B;j… to;jump to",
                "B;A B;pass A to B",
                "B;j…  t…;jump to",
                "B;' j… t…';jump to",
                "B;a…;apple",
                "B;ju… t…;jump to",
                // C: 무엇이든
                "C;a;apple",
                // D: 한 글자, x 어긋남, 품사 목록 밖, 꼴 다름, 뜻 빈칸
                "D;a;apples",
                "D;b (사과들 · 명);apples",
                "D;a (사과들 · 수);apples",
                "D;a (사과들, 명);apples",
                "D;a(사과들 · 명);apples",
                "D;a ( · 명);apples",
                "D;ab (사과들 · 명);apples",
                "D;'a (사과들 · 명) ';apples",
                // 모르는 영역
                "E;-;apple",
            })
    void 거부하는_모양(String section, String hint, String answer) {
        assertThat(WordTestHints.problem(section, hint, answer)).isPresent();
    }

    @ParameterizedTest(name = "[{index}] D hint 빈칸 → 거부")
    @CsvSource(
            nullValues = "-",
            value = {"-"})
    void D는_hint가_있어야_한다(String hint) {
        assertThat(WordTestHints.problem("D", hint, "apples")).isPresent();
    }

    @ParameterizedTest(name = "[{index}] {0} hint \"{1}\" → 인쇄된 글자 {2}")
    @CsvSource(
            delimiter = ';',
            nullValues = "-",
            value = {
                "B;a;a",
                "B;A;a",
                "B;j… t…;-",
                "B;p… A t… B;-",
                "B;-;-",
                "D;a (사과들 · 명);a",
                "D;A (사과들 · 명);a",
                "D;a;-",
                // A 품사·C는 인쇄된 첫 글자가 아님
                "A;명;-",
                "A;-;-",
                "C;-;-",
                "C;a;-",
            })
    void 인쇄된_첫_글자(String section, String hint, String expected) {
        assertThat(WordTestHints.printedLetter(section, hint)).isEqualTo(Optional.ofNullable(expected));
    }

    @ParameterizedTest(name = "[{index}] 영역 \"{0}\" → 예외")
    @CsvSource(
            delimiter = ';',
            nullValues = "-",
            value = {"b;a", "E;a", "b;-"})
    void 인쇄된_첫_글자는_모르는_영역이면_조용히_빈_값을_주지_않는다(String section, String hint) {
        // 빈 값이면 인쇄된 글자 뒤에 이어 쓴 답이 오류 없이 wrong이 된다
        assertThatThrownBy(() -> WordTestHints.printedLetter(section, hint))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
