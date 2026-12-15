package com.jglearning.jg4seasons.infra;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.FileSystemResource;

/** 운영 기본 설정(main application.yaml)의 값. 프로파일 없이 뜨는 운영 서버가 이 값을 쓴다. */
class ApplicationYamlTest {

    private static Properties mainApplicationYaml() {
        YamlPropertiesFactoryBean factory = new YamlPropertiesFactoryBean();
        // 클래스패스로 읽으면 나중에 생길 test 쪽 application.yaml이 먼저 잡힌다. 운영 파일을 경로로 직접 읽는다
        factory.setResources(new FileSystemResource("src/main/resources/application.yaml"));
        return factory.getObject();
    }

    @Test
    void 운영_기본값은_api_docs를_끈다() {
        assertThat(mainApplicationYaml().getProperty("springdoc.api-docs.enabled"))
                .isEqualTo("false");
    }

    @Test
    void 운영_JDBC_시간대는_UTC다() {
        // 서버 기본 시간대(KST)로 저장되면 시점 비교와 날짜 판정이 9시간 어긋난다
        assertThat(mainApplicationYaml().getProperty("spring.jpa.properties.hibernate.jdbc.time_zone"))
                .isEqualTo("UTC");
    }

    @Test
    void 운영_설정의_비밀값은_기본값_없는_환경_변수_자리뿐이다() {
        // 기본값이 있으면 환경 변수를 빠뜨린 운영 서버가 그 값으로 뜬다. 비어 있으면 AuthProperties가 기동을 막는다
        Properties yaml = mainApplicationYaml();
        assertThat(yaml.getProperty("jg4seasons.auth.personal-code-pepper"))
                .isEqualTo("${JG4SEASONS_PERSONAL_CODE_PEPPER:}");
        assertThat(yaml.getProperty("jg4seasons.auth.jwt-secret")).isEqualTo("${JG4SEASONS_JWT_SECRET:}");
        // 개인 코드 암호화 키(ADR 0054). 이름은 운영 파라미터 저장소와 deploy.sh REQUIRED_PARAMS에 묶여 있다
        assertThat(yaml.getProperty("jg4seasons.auth.personal-code-keys[1]"))
                .isEqualTo("${JG4SEASONS_PERSONAL_CODE_KEY_1:}");
        assertThat(yaml.getProperty("jg4seasons.auth.personal-code-key-active"))
                .isEqualTo("${JG4SEASONS_PERSONAL_CODE_KEY_ACTIVE:1}");
    }

    @Test
    void readiness는_DB에_닿아야_UP이다() {
        // 배포 스크립트가 readiness를 보고 새 슬롯으로 옮긴다. DB에 닿기 전에 UP이면 고장 난 슬롯으로 옮긴다
        Properties yaml = mainApplicationYaml();
        assertThat(yaml.getProperty("management.endpoint.health.probes.enabled"))
                .isEqualTo("true");
        assertThat(yaml.getProperty("management.endpoint.health.group.readiness.include"))
                .isEqualTo("readinessState,db");
        assertThat(yaml.getProperty("management.endpoints.web.exposure.include"))
                .isEqualTo("health,prometheus");
    }

    @Test
    void 운영_설정은_지표_내보내기를_끄지_않는다() {
        // 테스트 설정은 내보내기를 직접 켠다. 운영 설정에서 꺼도 MetricsEndpointTest는 통과하므로 운영 파일을 따로 본다(없으면 켜짐)
        Properties yaml = mainApplicationYaml();
        assertThat(String.valueOf(yaml.get("management.prometheus.metrics.export.enabled")))
                .isNotEqualTo("false");
        assertThat(String.valueOf(yaml.get("management.defaults.metrics.export.enabled")))
                .isNotEqualTo("false");
    }

    @Test
    void 종료_대기는_컨테이너_정지_대기_30초보다_짧다() {
        assertThat(mainApplicationYaml().getProperty("spring.lifecycle.timeout-per-shutdown-phase"))
                .isEqualTo("20s");
    }

    @Test
    void 스키마는_Flyway가_만들고_JPA는_검증만_한다() {
        assertThat(mainApplicationYaml().getProperty("spring.jpa.hibernate.ddl-auto"))
                .isEqualTo("validate");
    }
}
