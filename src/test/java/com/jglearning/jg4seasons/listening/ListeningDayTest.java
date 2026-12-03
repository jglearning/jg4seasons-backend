package com.jglearning.jg4seasons.listening;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.jglearning.jg4seasons.listening.api.ListeningDay;
import org.junit.jupiter.api.Test;

class ListeningDayTest {

    @Test
    void 음수와_들은_학생이_쌍보다_많은_값은_거부한다() {
        assertThatIllegalArgumentException().isThrownBy(() -> new ListeningDay(-1, 0, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> new ListeningDay(0, -1, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> new ListeningDay(0, 0, -1));
        assertThatIllegalArgumentException().isThrownBy(() -> new ListeningDay(2, 1, 0));
    }

    @Test
    void 영과_보통_값은_허용한다() {
        assertThatCode(() -> new ListeningDay(0, 0, 0)).doesNotThrowAnyException();
        assertThatCode(() -> new ListeningDay(1, 3, 2)).doesNotThrowAnyException();
    }
}
