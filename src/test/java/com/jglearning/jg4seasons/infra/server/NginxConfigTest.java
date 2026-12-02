package com.jglearning.jg4seasons.infra.server;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.output.OutputFrame;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 운영의 Nginx 설정(infra/nginx/conf.d/app.conf)을 실제 nginx로 띄우고, 앱 자리에 받은 헤더를 그대로 돌려주는 nginx를 둔다. 앱은
 * X-Forwarded-For의 값을 클라이언트 IP로 믿는다(요청 한도·코드 찍기 잠금). 그 값을 이 설정이 정한다. 스프링 컨텍스트를 쓰지 않는다.
 */
@Testcontainers
class NginxConfigTest {

    private static final DockerImageName NGINX = DockerImageName.parse("nginx:1.28");

    private static final String ECHO_CONF = """
			server {
				listen 8080;
				# 기본값도 1MB라 끄지 않으면 앞단의 한도가 없어져도 여기서 413이 난다
				client_max_body_size 0;
				location / {
					default_type text/plain;
					add_header X-Request-Id "rid-echo" always;
					return 200 "xff=[$http_x_forwarded_for] proto=[$http_x_forwarded_proto] xfhost=[$http_x_forwarded_host] xfport=[$http_x_forwarded_port] fwd=[$http_forwarded] uri=[$request_uri]";
				}
			}
			""";

    private static final Network NETWORK = Network.newNetwork();

    @Container
    private static final GenericContainer<?> APP = new GenericContainer<>(NGINX)
            .withNetwork(NETWORK)
            .withNetworkAliases("app-echo")
            .withCopyToContainer(Transferable.of(ECHO_CONF), "/etc/nginx/conf.d/default.conf");

    /** 전송용 로그 폴더(운영은 서버 폴더를 연결). 경로에 변수가 있어 작업 프로세스(nginx 사용자)가 파일을 만든다 */
    private static final String SHIP_DIR = "/var/log/jg4s";

    // 운영은 서버 폴더를 연결한다. 시험은 컨테이너 안에 만든다(주인 nginx)
    private static final String[] START_WITH_SHIP_DIR = {
        "sh", "-c", "mkdir -p " + SHIP_DIR + " && chown nginx " + SHIP_DIR + " && exec nginx -g 'daemon off;'"
    };

    @Container
    private static final GenericContainer<?> FRONT = new GenericContainer<>(NGINX)
            .withNetwork(NETWORK)
            .dependsOn(APP)
            .withExposedPorts(80)
            .withCommand(START_WITH_SHIP_DIR)
            .withCopyFileToContainer(
                    MountableFile.forHostPath(Path.of("infra/nginx/conf.d/app.conf")), "/etc/nginx/conf.d/default.conf")
            .withCopyToContainer(Transferable.of("server app-echo:8080;\n"), "/etc/nginx/upstream/active.conf");

    private static final Set<String> SHIP_FIELDS = Set.of(
            "time", "status", "method", "route", "request_time", "upstream_time", "upstream_status", "bytes", "rid");

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private static final int ONE_MB = 1024 * 1024;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void 클라이언트_IP는_CloudFront_Viewer_Address에서_IP만_떼고_요청이_보낸_X_Forwarded_For는_버린다() throws Exception {
        String echoed = get("/api/x", "CloudFront-Viewer-Address", "203.0.113.5:51234", "X-Forwarded-For", "6.6.6.6");

        assertThat(echoed).contains("xff=[203.0.113.5]");
    }

    @Test
    void IPv6_주소도_끝의_포트만_뗀다() throws Exception {
        assertThat(get("/api/x", "CloudFront-Viewer-Address", "2001:db8::1:443"))
                .contains("xff=[2001:db8::1]");
    }

    @Test
    void CloudFront를_거치지_않은_요청에는_X_Forwarded_For를_싣지_않는다() throws Exception {
        // 앱은 접속 주소(Nginx)를 쓴다. 요청이 보낸 값이 그대로 넘어가면 아무 IP나 적어 한도를 피할 수 있다.
        assertThat(get("/api/x", "X-Forwarded-For", "6.6.6.6")).contains("xff=[]");
    }

    @Test
    void 요청이_보낸_호스트_포트_전달_헤더는_앱에_닿지_않는다() throws Exception {
        // Tomcat의 remoteip는 X-Forwarded-Host·Port도 읽는다. 요청자가 앱이 보는 서버 이름·포트를 바꾸지 못하게 비운다.
        String echoed = get(
                "/api/x",
                "X-Forwarded-Host",
                "evil.example",
                "X-Forwarded-Port",
                "8443",
                "Forwarded",
                "for=6.6.6.6;host=evil.example");

        assertThat(echoed).contains("xfhost=[]", "xfport=[]", "fwd=[]");
    }

    @Test
    void 원래_프로토콜은_CloudFront_Forwarded_Proto에서_https만_https로_옮긴다() throws Exception {
        assertThat(get("/api/x", "CloudFront-Forwarded-Proto", "https")).contains("proto=[https]");
        assertThat(get("/api/x", "CloudFront-Forwarded-Proto", "gopher", "X-Forwarded-Proto", "https"))
                .contains("proto=[http]");
    }

    @Test
    void api_health는_앱의_readiness로_넘기고_actuator는_바깥에_내지_않는다() throws Exception {
        assertThat(get("/api/health")).contains("uri=[/actuator/health/readiness]");
        assertThat(status("/actuator/health")).isEqualTo(404);
        assertThat(status("/actuator/prometheus")).isEqualTo(404);
        assertThat(status("/")).isEqualTo(404);
    }

    // proxy_pass 끝에 /를 붙이거나 location을 바꾸면 앱에 /v1/...이 가서 모든 API가 404가 된다. 배포 확인(/api/health)은 다른 location이라 못 잡는다
    @Test
    void api_요청은_경로와_쿼리를_그대로_앱에_넘긴다() throws Exception {
        assertThat(get("/api/v1/student/home?lesson=L2-B1-05&x=1"))
                .contains("uri=[/api/v1/student/home?lesson=L2-B1-05&x=1]");
    }

    @Test
    void api_ping은_앱_없이_Nginx가_답한다() throws Exception {
        HttpResponse<String> response = send("/api/ping");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("ok\n");
    }

    @Test
    void 요청_로그는_JSON_한_줄이고_응답_시간과_요청_ID가_있다() throws Exception {
        get("/api/v1/student/home?lesson=L2-B1-05");

        JsonNode line = logLineFor("/api/v1/student/home");
        assertThat(line.get("status").isNumber()).isTrue();
        assertThat(line.get("status").asInt()).isEqualTo(200);
        assertThat(line.get("method").asString()).isEqualTo("GET");
        assertThat(line.get("route").asString()).isEqualTo("/api/v1/student/home");
        assertThat(line.get("request_time").isNumber()).isTrue();
        assertThat(line.get("request_time").asDouble()).isGreaterThanOrEqualTo(0);
        // 재시도하면 "0.001, 0.002", Nginx가 답하면 빈 값이라 숫자가 아니라 문자열이다
        assertThat(line.get("upstream_time").isString()).isTrue();
        assertThat(line.get("upstream_time").asString()).isNotEmpty();
        assertThat(line.get("bytes").isNumber()).isTrue();
        assertThat(line.get("rid").asString()).isEqualTo("rid-echo");
        assertThat(line.get("time").asString()).endsWith("+00:00");
        // 클라이언트 IP 등 정하지 않은 칸이 늘지 않게
        assertThat(line.propertyNames())
                .containsExactlyInAnyOrder(
                        "time", "status", "method", "route", "uri", "request_time", "upstream_time", "bytes", "rid");
    }

    // 칸 검사는 JSON 줄만 본다. 다른 형식의 요청 로그가 더해져 쿼리나 IP가 남는 것은 출력 전체에서 찾는다
    @Test
    void 쿼리와_클라이언트_IP는_어느_요청_로그에도_남지_않는다() throws Exception {
        get(
                "/api/log-privacy?secret=query-marker",
                "CloudFront-Viewer-Address",
                "203.0.113.77:51234",
                "X-Forwarded-For",
                "198.51.100.77");
        logLineFor("/api/log-privacy");
        get("/api/after-log-check");
        logLineFor("/api/after-log-check");

        String stdout = FRONT.getLogs(OutputFrame.OutputType.STDOUT);
        assertThat(stdout).doesNotContain("query-marker", "203.0.113.77", "198.51.100.77");
        assertThat(stdout.lines().filter(line -> line.contains("/api/log-privacy")))
                .singleElement()
                .asString()
                .startsWith("{");
    }

    @Test
    void 운영과_같은_버전의_nginx로_시험한다() throws Exception {
        assertThat(Files.readAllLines(Path.of("infra/app/compose.yaml")))
                .filteredOn(line -> line.strip().startsWith("image: nginx:"))
                .singleElement()
                .asString()
                .isEqualToIgnoringWhitespace("image: " + NGINX.asCanonicalNameString());
    }

    // 컨트롤러에 경로를 더하고 설정의 map에 빠뜨리면 그 경로가 other로 섞인다
    @Test
    void 명세의_모든_경로는_자기_경로_틀로_묶인다() throws Exception {
        JsonNode spec = JSON.readTree(Files.readString(Path.of("docs/api/openapi.json")));
        Map<String, String> routeByUri = new LinkedHashMap<>();
        for (String route : spec.get("paths").propertyNames()) {
            String uri = route.replace("{lessonCode}", "L2-B1-05")
                    .replace("{bookCode}", "G-B1")
                    .replaceAll("\\{[^/]+}", "7");
            assertThat(routeByUri.put(uri, route)).as("예시 주소가 겹침: %s", uri).isNull();
        }
        assertThat(routeByUri).isNotEmpty();

        for (String uri : routeByUri.keySet()) {
            get(uri);
        }

        Map<String, String> wrong = new LinkedHashMap<>();
        routeByUri.forEach((uri, route) -> {
            String logged = logLineFor(uri).get("route").asString();
            if (!logged.equals(route)) {
                wrong.put(route, logged);
            }
        });
        assertThat(wrong).as("경로 틀 → 로그에 남은 route").isEmpty();
    }

    @Test
    void 명세_밖_경로는_other로_묶는다() throws Exception {
        for (String uri : new String[] {"/api/wp-login.php", "/api/v1/student/home/extra"}) {
            get(uri);

            assertThat(logLineFor(uri).get("route").asString()).as(uri).isEqualTo("other");
        }
    }

    @Test
    void 경로에_따옴표가_있어도_로그는_JSON이다() throws Exception {
        get("/api/v1/student/lessons/a%22b%5C");

        assertThat(logLineFor("/api/v1/student/lessons/a\"b\\").get("route").asString())
                .isEqualTo("/api/v1/student/lessons/{lessonCode}");
    }

    @Test
    void 바깥_감시_요청은_로그에_남기지_않는다() throws Exception {
        get("/api/ping");
        get("/api/health");
        // 로그는 응답 뒤에 써진다. 나중에 보낸 요청의 줄이 나온 다음에 본다
        get("/api/after-monitoring");
        logLineFor("/api/after-monitoring");

        assertThat(FRONT.getLogs(OutputFrame.OutputType.STDOUT)).doesNotContain("/api/ping", "/api/health");
    }

    // 앱에는 flush 본문의 크기 한도가 없다. 모든 요청이 거치는 이 설정이 막는다
    @Test
    void 본문이_1MB를_넘으면_앱에_닿지_않고_413이다() throws Exception {
        HttpResponse<String> response = post("/api/v1/listening/flush?body=over", ONE_MB + 1);

        assertThat(response.statusCode()).isEqualTo(413);
        JsonNode line = logLineFor("/api/v1/listening/flush", 413);
        assertThat(line.get("route").asString()).isEqualTo("/api/v1/listening/flush");
        assertThat(line.get("upstream_time").asString()).isEmpty();
        assertThat(line.get("rid").asString()).isEmpty();
        // 전송용 줄도 업스트림 항목은 "-"가 아니라 빈 값(escape=json은 값이 없는 변수를 빈 값으로 쓴다)
        JsonNode ship = shipLineFor(FRONT, "/api/v1/listening/flush", 413);
        assertThat(ship.get("upstream_status").asString()).isEmpty();
        assertThat(ship.get("upstream_time").asString()).isEmpty();
        // 나중에 보낸 요청이 앱 로그에 나온 다음에 본다(늦게 써진 줄을 놓치지 않게)
        get("/api/after-body-limit");
        Awaitility.await("앱 로그")
                .atMost(Duration.ofSeconds(5))
                .until(() -> APP.getLogs(OutputFrame.OutputType.STDOUT).contains("/api/after-body-limit"));
        assertThat(APP.getLogs(OutputFrame.OutputType.STDOUT)).doesNotContain("body=over");
    }

    @Test
    void 본문이_1MB면_앱에_넘긴다() throws Exception {
        HttpResponse<String> response = post("/api/v1/listening/flush?body=limit", ONE_MB);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("uri=[/api/v1/listening/flush?body=limit]");
        // 위 테스트의 "앱 로그에 없다"가 뜻이 있으려면 앱에 닿은 요청은 쿼리까지 앱 로그에 남아야 한다
        Awaitility.await("앱 로그")
                .atMost(Duration.ofSeconds(5))
                .until(() -> APP.getLogs(OutputFrame.OutputType.STDOUT).contains("body=limit"));
    }

    // ---- 전송용 로그(#105, ADR 0044): 주소·IP 없이 9개 항목, 1시간마다 새 파일 ----

    @Test
    void 전송용_로그는_시간_이름의_파일에_9개_항목만_쓴다() throws Exception {
        get("/api/v1/me/settings");

        JsonNode line = shipLineFor(FRONT, "/api/v1/me/settings", 200);
        assertThat(line.propertyNames()).containsExactlyInAnyOrderElementsOf(SHIP_FIELDS);
        assertThat(line.get("time").asString()).endsWith("+00:00");
        assertThat(line.get("rid").asString()).isEqualTo("rid-echo");
        // Nginx가 직접 답하면 빈 값, 업스트림 서버가 둘 이상이면 쉼표로 이은 값이라 숫자가 아니라 문자열이다
        assertThat(line.get("upstream_time").isString()).isTrue();
        assertThat(line.get("upstream_status").isString()).isTrue();
        assertThat(line.get("upstream_status").asString()).isEqualTo("200");
        assertThat(shipFiles(FRONT))
                .isNotEmpty()
                .allMatch(name -> name.matches("access-\\d{4}-\\d\\d-\\d\\dT\\d\\d\\.log"));
        // 모든 줄이 같은 9개 항목(다른 시험이 남긴 줄 포함)
        assertThat(shipLines(FRONT))
                .allSatisfy(node -> assertThat(node.propertyNames()).containsExactlyInAnyOrderElementsOf(SHIP_FIELDS));
    }

    @Test
    void 전송용_로그에는_실제_주소_쿼리_IP_브라우저_정보가_없다() throws Exception {
        get(
                "/api/v1/teacher/classes/912345/students/954321?token=ship-secret-marker",
                "CloudFront-Viewer-Address",
                "203.0.113.99:51234",
                "X-Forwarded-For",
                "198.51.100.99",
                "User-Agent",
                "ua-ship-marker",
                "Referer",
                "ref-ship-marker");

        shipLineFor(FRONT, "/api/v1/teacher/classes/{classId}/students/{studentId}", 200);
        assertThat(shipContent(FRONT))
                .doesNotContain(
                        "912345",
                        "954321",
                        "ship-secret-marker",
                        "203.0.113.99",
                        "198.51.100.99",
                        "ua-ship-marker",
                        "ref-ship-marker");
    }

    @Test
    void 바깥_감시_요청은_전송용_로그에도_남지_않는다() throws Exception {
        get("/api/v1/me");
        shipLineFor(FRONT, "/api/v1/me", 200);
        int before = shipLines(FRONT).size();

        get("/api/ping");
        get("/api/health");
        get("/api/v1/me");
        Awaitility.await("감시 요청 뒤 전송용 로그")
                .atMost(Duration.ofSeconds(5))
                .until(() -> shipLines(FRONT).size() > before);

        assertThat(shipLines(FRONT)).hasSize(before + 1);
    }

    // 앱이 응답하지 못해 Nginx가 502를 낸 줄도 깨지지 않아야 한다(깨지면 수집에서 버려진다)
    @Test
    void 앱에_닿지_못한_502도_JSON이고_업스트림_항목은_문자열이다() throws Exception {
        try (GenericContainer<?> front = new GenericContainer<>(NGINX)
                .withExposedPorts(80)
                .withCommand(START_WITH_SHIP_DIR)
                .withCopyFileToContainer(
                        MountableFile.forHostPath(Path.of("infra/nginx/conf.d/app.conf")),
                        "/etc/nginx/conf.d/default.conf")
                // 연결이 바로 거부되는 주소
                .withCopyToContainer(Transferable.of("server 127.0.0.1:9;\n"), "/etc/nginx/upstream/active.conf")) {
            front.start();
            HttpRequest request = HttpRequest.newBuilder(URI.create(
                            "http://" + front.getHost() + ":" + front.getMappedPort(80) + "/api/v1/student/home"))
                    .build();

            assertThat(HTTP.send(request, HttpResponse.BodyHandlers.ofString()).statusCode())
                    .isEqualTo(502);
            JsonNode line = shipLineFor(front, "/api/v1/student/home", 502);
            assertThat(line.get("upstream_status").isString()).isTrue();
            assertThat(line.get("upstream_status").asString()).isEqualTo("502");
            assertThat(line.get("upstream_time").isString()).isTrue();
            assertThat(line.get("rid").asString()).isEmpty();
        }
    }

    // 경로에 변수가 있어 시작할 때 파일을 열지 않는다. 폴더 문제로 사이트가 멈추지 않고 기록만 빠진다(감시의 4s-logs-missing 알림이 잡는다)
    @Test
    void 전송용_폴더가_없어도_nginx는_시작하고_요청에_답한다() throws Exception {
        try (GenericContainer<?> front = new GenericContainer<>(NGINX)
                .withExposedPorts(80)
                .withCopyFileToContainer(
                        MountableFile.forHostPath(Path.of("infra/nginx/conf.d/app.conf")),
                        "/etc/nginx/conf.d/default.conf")
                .withCopyToContainer(Transferable.of("server 127.0.0.1:9;\n"), "/etc/nginx/upstream/active.conf")) {
            front.start();
            HttpRequest request = HttpRequest.newBuilder(
                            URI.create("http://" + front.getHost() + ":" + front.getMappedPort(80) + "/api/ping"))
                    .build();

            assertThat(HTTP.send(request, HttpResponse.BodyHandlers.ofString()).statusCode())
                    .isEqualTo(200);
            HttpRequest api = HttpRequest.newBuilder(
                            URI.create("http://" + front.getHost() + ":" + front.getMappedPort(80) + "/api/v1/me"))
                    .build();
            assertThat(HTTP.send(api, HttpResponse.BodyHandlers.ofString()).statusCode())
                    .isEqualTo(502);
            Awaitility.await("기록 실패가 오류 로그에 남음")
                    .atMost(Duration.ofSeconds(5))
                    .until(() -> front.getLogs(OutputFrame.OutputType.STDERR).contains("/var/log/jg4s/access-"));
        }
    }

    @Test
    void 운영_compose는_전송용_폴더를_Nginx에_연결한다() throws Exception {
        assertThat(Files.readAllLines(Path.of("infra/app/compose.yaml")))
                .anySatisfy(line -> assertThat(line.strip()).isEqualTo("- /opt/jg4seasons/nginx/ship:" + SHIP_DIR));
    }

    /** 전송용 로그에서 이 경로 틀·상태의 줄이 나올 때까지 기다린다 */
    private static JsonNode shipLineFor(GenericContainer<?> front, String route, int status) {
        return Awaitility.await("전송용 로그 " + route + " " + status)
                .atMost(Duration.ofSeconds(5))
                .pollInterval(Duration.ofMillis(100))
                .until(
                        () -> shipLines(front).stream()
                                .filter(node -> node.path("route").asString().equals(route)
                                        && node.path("status").asInt() == status)
                                .reduce((first, second) -> second)
                                .orElse(null),
                        Objects::nonNull);
    }

    /** 전송용 로그의 모든 줄. 하나라도 JSON이 아니면 실패한다(수집에서 버려지는 줄) */
    private static List<JsonNode> shipLines(GenericContainer<?> front) throws Exception {
        return shipContent(front)
                .lines()
                .filter(line -> !line.isBlank())
                .map(JSON::readTree)
                .toList();
    }

    private static String shipContent(GenericContainer<?> front) throws Exception {
        return front.execInContainer("sh", "-c", "cat " + SHIP_DIR + "/access-*.log 2>/dev/null")
                .getStdout();
    }

    private static List<String> shipFiles(GenericContainer<?> front) throws Exception {
        return front.execInContainer("sh", "-c", "ls " + SHIP_DIR)
                .getStdout()
                .lines()
                .filter(name -> !name.isBlank())
                .toList();
    }

    /** 그 주소의 마지막 요청 로그가 이 상태 코드가 될 때까지 기다린다. 그보다 앞선 로그는 찾지 않는다 */
    private static JsonNode logLineFor(String uri, int status) {
        return Awaitility.await("요청 로그 " + uri + " " + status)
                .atMost(Duration.ofSeconds(5))
                .pollInterval(Duration.ofMillis(50))
                .until(
                        () -> requestLogs().get(uri),
                        line -> line != null && line.get("status").asInt() == status);
    }

    /** 그 주소(쿼리 없이, 디코딩한 값)의 마지막 요청 로그. Nginx는 응답을 보낸 뒤에 로그를 써서 잠깐 기다린다 */
    private static JsonNode logLineFor(String uri) {
        return Awaitility.await("요청 로그 " + uri)
                .atMost(Duration.ofSeconds(5))
                .pollInterval(Duration.ofMillis(50))
                .until(() -> requestLogs().get(uri), Objects::nonNull);
    }

    private static Map<String, JsonNode> requestLogs() {
        Map<String, JsonNode> lastByUri = new HashMap<>();
        FRONT.getLogs(OutputFrame.OutputType.STDOUT)
                .lines()
                .filter(line -> line.startsWith("{"))
                .forEach(line -> {
                    try {
                        JsonNode node = JSON.readTree(line);
                        lastByUri.put(node.path("uri").asString(), node);
                    } catch (JacksonException e) {
                        // 깨진 줄은 없는 것으로 본다. 그 요청의 줄을 기다리는 테스트가 실패한다
                    }
                });
        return lastByUri;
    }

    private static String get(String path, String... headers) throws Exception {
        HttpResponse<String> response = send(path, headers);
        assertThat(response.statusCode()).isEqualTo(200);
        return response.body();
    }

    private static int status(String path) throws Exception {
        return send(path).statusCode();
    }

    private static HttpResponse<String> post(String path, int bodyBytes) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://" + FRONT.getHost() + ":" + FRONT.getMappedPort(80) + path))
                .POST(HttpRequest.BodyPublishers.ofByteArray(new byte[bodyBytes]))
                .build();
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> send(String path, String... headers) throws Exception {
        HttpRequest.Builder request =
                HttpRequest.newBuilder(URI.create("http://" + FRONT.getHost() + ":" + FRONT.getMappedPort(80) + path));
        if (headers.length > 0) {
            request.headers(headers);
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
