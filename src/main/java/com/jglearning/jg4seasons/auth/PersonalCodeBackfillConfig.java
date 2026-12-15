package com.jglearning.jg4seasons.auth;

import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;

/**
 * 개인 코드 암호문 일회성 작업(ADR 0054). {@code --jg4seasons.personal-code-backfill.mode=fill|verify|rewrap}을 주면 서버가 뜬 뒤 그 모드를 돌리고
 * 끝난다. 콘텐츠 import처럼 8080과 겹치지 않게 {@code --server.port=0}으로 띄운다. 모르는 모드는 기동 실패.
 */
@Configuration
@ConditionalOnProperty(PersonalCodeBackfillConfig.MODE)
class PersonalCodeBackfillConfig {

    static final String MODE = "jg4seasons.personal-code-backfill.mode";

    @Bean
    @Order(100) // 첫 학원·개발 시드 다음
    PersonalCodeBackfillRunner personalCodeBackfillRunner(
            PersonalCodeBackfill backfill,
            @Value("${" + MODE + "}") String mode,
            ConfigurableApplicationContext context) {
        return new PersonalCodeBackfillRunner(
                backfill,
                PersonalCodeBackfillRunner.Mode.valueOf(mode.trim().toUpperCase(Locale.ROOT)),
                code -> System.exit(SpringApplication.exit(context, () -> code)));
    }
}
