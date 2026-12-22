plugins {
	java
	id("org.springframework.boot") version "4.1.2"
	id("io.spring.dependency-management") version "1.1.7"
	id("com.diffplug.spotless") version "8.11.0"
}

group = "com.jglearning"
version = "0.0.1-SNAPSHOT"

// Spring Boot 4.1.2가 관리하는 톰캣 11.0.27에 CVE-2026-118028(이미지 검사 CRITICAL). Boot가 11.0.29 이상을 포함하면 이 줄 삭제
extra["tomcat.version"] = "11.0.29"

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(21)
	}
}

repositories {
	mavenCentral()
}

dependencies {
	implementation("org.springframework.boot:spring-boot-starter-actuator")
	implementation("org.springframework.boot:spring-boot-starter-data-jpa")
	implementation("org.springframework.boot:spring-boot-starter-flyway")
	implementation("org.springframework.boot:spring-boot-starter-security")
	// access JWT(HS256) 발급·검증. Boot 4에서 이름이 바뀜(옛 spring-boot-starter-oauth2-resource-server는 deprecated)
	implementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server")
	implementation("org.springframework.boot:spring-boot-starter-validation")
	implementation("org.springframework.boot:spring-boot-starter-webmvc")
	implementation("org.flywaydb:flyway-mysql")
	implementation("org.springdoc:springdoc-openapi-starter-webmvc-api:3.2.0")
	// 숙제 사진 저장소(S3 presigned·HeadObject). HTTP 클라이언트는 JDK URLConnection 하나만(netty·apache 제외 — 의존성 최소)
	implementation(platform("software.amazon.awssdk:bom:2.59.8"))
	implementation("software.amazon.awssdk:s3") {
		exclude(group = "software.amazon.awssdk", module = "netty-nio-client")
		exclude(group = "software.amazon.awssdk", module = "apache-client")
		exclude(group = "software.amazon.awssdk", module = "apache5-client")
	}
	implementation("software.amazon.awssdk:url-connection-client")
	// 단어시험 답안지 읽기(Anthropic 공식 Java SDK)
	implementation("com.anthropic:anthropic-java:3.13.0")
	compileOnly("org.projectlombok:lombok")
	runtimeOnly("com.mysql:mysql-connector-j")
	// /actuator/prometheus. 버전은 Boot가 정한다
	runtimeOnly("io.micrometer:micrometer-registry-prometheus")
	annotationProcessor("org.projectlombok:lombok")
	testImplementation("org.springframework.boot:spring-boot-starter-actuator-test")
	testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
	testImplementation("org.springframework.boot:spring-boot-starter-flyway-test")
	testImplementation("org.springframework.boot:spring-boot-starter-security-test")
	testImplementation("org.springframework.boot:spring-boot-starter-validation-test")
	testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
	testImplementation("org.springframework.boot:spring-boot-testcontainers")
	testImplementation("com.tngtech.archunit:archunit-junit5:1.5.1")
	testImplementation("org.testcontainers:testcontainers-junit-jupiter")
	testImplementation("org.testcontainers:testcontainers-mysql")
	testCompileOnly("org.projectlombok:lombok")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
	testAnnotationProcessor("org.projectlombok:lombok")
}

spotless {
	java {
		target("src/**/*.java")
		palantirJavaFormat("2.103.0")
		removeUnusedImports()
		importOrder()
		trimTrailingWhitespace()
		endWithNewline()
	}
}

// 단어시험 채점 평가 도구(이슈 #144). 운영 코드(main)를 쓰지만 운영 jar에는 들어가지 않는다.
// 순수 로직은 test가 eval 출력을 클래스패스에 받아 CI에서 시험, 실행은 gradingEval 작업으로만
val eval = sourceSets.create("eval") {
	compileClasspath += sourceSets.main.get().output + sourceSets.main.get().compileClasspath
	runtimeClasspath += sourceSets.main.get().output + sourceSets.main.get().runtimeClasspath
}
sourceSets.test {
	compileClasspath += eval.output
	runtimeClasspath += eval.output
}

// 실행: ./gradlew gradingEval --args='--set "<dir>" --out <dir> ...' (JavaExec 기본 --args라 따옴표 안 공백 유지. 어떤 작업도 이 작업에 의존하지 않는다 — build·CI에서 돌지 않음)
tasks.register<JavaExec>("gradingEval") {
	description = "단어시험 채점 평가셋 실행(모델 호출, 비용 발생)"
	classpath = eval.runtimeClasspath
	mainClass = "com.jglearning.gradingeval.GradingEvalMain"
}

// 이미지(Dockerfile)가 이 이름으로 받는다. 실행할 수 없는 plain jar는 만들지 않는다
tasks.bootJar {
	archiveFileName = "app.jar"
	// 평가 코드가 운영 jar에 섞이면 빌드 실패(CI 포함 매 빌드 확인)
	doLast {
		// archiveFile은 작업이 끝나기 전에 읽을 수 없어(Gradle 9) 출력 파일로 연다
		val leaked = zipTree(outputs.files.singleFile).matching { include("**/com/jglearning/gradingeval/**") }.files
		if (leaked.isNotEmpty()) {
			throw GradleException("운영 jar에 평가 코드가 들어감: ${leaked.size}개")
		}
	}
}

tasks.jar {
	enabled = false
}

tasks.withType<Test> {
	useJUnitPlatform()
}

// --tests 필터는 같은 작업 안의 다른 필터와 AND로 묶여 tasks.test에 더할 수 없어 따로 둔다
val nginxConfigTest by tasks.registering(Test::class) {
	description = "Nginx 설정 시험(재생성한 openapi.json의 경로가 route map에 모두 있는지 포함)"
	testClassesDirs = sourceSets.test.get().output.classesDirs
	classpath = sourceSets.test.get().runtimeClasspath
	filter.includeTestsMatching("*NginxConfigTest")
	mustRunAfter(tasks.test)
	inputs.files("docs/api/openapi.json").withPropertyName("openapiSpec")
	inputs.dir("infra/nginx").withPropertyName("nginxConfig")
	inputs.file("infra/app/compose.yaml").withPropertyName("appCompose")
}

// 웹 DTO 스키마 이름 겹침 시험. 겹치면 springdoc이 스키마 하나로 합쳐 openapi.json의 한 경로가 다른 경로 형식을 가리킨다
val schemaNameTest by tasks.registering(Test::class) {
	description = "웹 DTO 스키마 이름 겹침 시험(openapi.json 재생성 뒤)"
	testClassesDirs = sourceSets.test.get().output.classesDirs
	classpath = sourceSets.test.get().runtimeClasspath
	filter.includeTestsMatching("*SchemaNameUniquenessTest")
	mustRunAfter(tasks.test)
}

// openapi.json 재생성: ./gradlew test --tests '*OpenApiSpecTest' -PwriteOpenApi=true (Nginx 설정·스키마 이름 시험이 뒤따라 돈다)
tasks.test {
	// -P로 준 값만 받는다. findProperty는 gradle.properties·환경 변수도 읽어 쓰기 모드가 조용히 켜질 수 있다
	systemProperty("openapi.write", gradle.startParameter.projectProperties["writeOpenApi"] ?: "false")
	// 파일이 없어도 되도록 files(최초 생성 전). 커밋본이 바뀌면 테스트를 다시 돈다
	inputs.files("docs/api/openapi.json").withPropertyName("openapiSpec")
	// NginxConfigTest가 읽는다. 설정만 바꿔도 테스트를 다시 돈다(입력으로 알리지 않으면 UP-TO-DATE로 건너뛴다)
	inputs.dir("infra/nginx").withPropertyName("nginxConfig")
	// NginxConfigTest가 운영의 nginx 버전을 읽는다
	inputs.file("infra/app/compose.yaml").withPropertyName("appCompose")
	// 재생성하면 새 명세로 Nginx 경로 틀 대조(route map 누락 세 번)와 스키마 이름 겹침 검사(두 번)까지
	if (gradle.startParameter.projectProperties["writeOpenApi"] == "true") {
		finalizedBy(nginxConfigTest, schemaNameTest)
	}
}
