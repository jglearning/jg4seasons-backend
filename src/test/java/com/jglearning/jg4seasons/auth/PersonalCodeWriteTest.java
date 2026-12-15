package com.jglearning.jg4seasons.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jayway.jsonpath.JsonPath;
import com.jglearning.jg4seasons.IntegrationTest;
import com.jglearning.jg4seasons.MutableClock;
import com.jglearning.jg4seasons.TestData;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;

/**
 * 개인 코드를 쓰는 모든 경로(ADR 0054)가 해시와 암호문을 함께 쓰고, 둘이 서로 일치한다: 학생 등록(무작위·지정) · 명단 가져오기 · 여러 명 재발급 · 한 명
 * 재발급(무작위·지정). 확인은 DB 행을 직접 읽어 ① 암호문·버전이 있고 ② 복호화한 값의 HMAC이 저장 해시와 같고 ③ 응답 평문과 같은지.
 */
@IntegrationTest
@Transactional
class PersonalCodeWriteTest {

    static final Instant NOON_KST = Instant.parse("2026-11-10T03:00:00Z");

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AuthCookieSupport cookies;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MutableClock clock;

    @Autowired
    EntityManager entityManager;

    @Autowired
    PersonalCodeHasher hasher;

    @Autowired
    PersonalCodeCipher cipher;

    TestData data;
    long academyId;
    long adminId;
    long classId;

    @BeforeEach
    void setUp() {
        clock.set(NOON_KST);
        data = new TestData(jdbc);
        academyId = data.academy("코드 쓰기 학원");
        adminId = data.staff(academyId, "관리자", "admin");
        classId = data.clazz(academyId, "L2-B1", "그린 A반", TestData.uniqueAccessCode(), "active");
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    @Test
    void 학생_등록_무작위와_지정() throws Exception {
        MvcTestResult result = post(
                "/api/v1/admin/classes/" + classId + "/students",
                "{\"students\":[{\"name\":\"가나\"},{\"name\":\"다라\",\"personalCode\":\"0420\"}]}");

        assertThat(result).hasStatus(201);
        List<Integer> ids = read(result, "$.created[*].id");
        List<String> codes = read(result, "$.created[*].personalCode");
        assertThat(codes.get(1)).isEqualTo("0420");
        assertStoredTogether(ids.get(0), codes.get(0));
        assertStoredTogether(ids.get(1), "0420");
    }

    @Test
    void 명단_가져오기() throws Exception {
        MvcTestResult result = post(
                "/api/v1/admin/roster-imports",
                "{\"classes\":[{\"existingClassId\":" + classId
                        + ",\"students\":[{\"name\":\"가나\"},{\"name\":\"다라\"}]}]}");

        assertThat(result).hasStatus2xxSuccessful();
        List<Integer> ids = read(result, "$.classes[0].students[*].id");
        List<String> codes = read(result, "$.classes[0].students[*].personalCode");
        assertThat(ids).hasSize(2);
        assertStoredTogether(ids.get(0), codes.get(0));
        assertStoredTogether(ids.get(1), codes.get(1));
    }

    @Test
    void 여러_명_재발급은_암호문도_새_코드로_바꾼다() throws Exception {
        long a = enrolledWithCode("가나", "1111");
        long b = enrolledWithCode("다라", "2222");
        byte[] before = cipherBytes(a);

        MvcTestResult result = post(
                "/api/v1/admin/classes/" + classId + "/students/personal-codes/regenerate",
                "{\"studentIds\":[" + a + "," + b + "]}");

        assertThat(result).hasStatusOk();
        List<String> codes = read(result, "$.items[*].personalCode");
        assertStoredTogether(a, codes.get(0));
        assertStoredTogether(b, codes.get(1));
        assertThat(cipherBytes(a)).isNotEqualTo(before);
    }

    @Test
    void 한_명_재발급_무작위() throws Exception {
        long a = enrolledWithCode("가나", "1111");

        MvcTestResult result = post("/api/v1/teacher/students/" + a + "/personal-code/regenerate", null);

        assertThat(result).hasStatusOk();
        String code = read(result, "$.personalCode");
        assertThat(code).isNotEqualTo("1111");
        assertStoredTogether(a, code);
    }

    @Test
    void 한_명_재발급_지정() throws Exception {
        long a = enrolledWithCode("가나", "1111");

        MvcTestResult result =
                post("/api/v1/teacher/students/" + a + "/personal-code/regenerate", "{\"personalCode\":\"0420\"}");

        assertThat(result).hasStatusOk();
        assertStoredTogether(a, "0420");
    }

    @Test
    void 다른_학생_행의_암호문을_옮겨_붙이면_풀리지_않는다() {
        long a = enrolledWithCode("가나", "1111");
        long b = enrolledWithCode("다라", "2222");
        jdbc.update(
                "update auth_identity set code_cipher = (select c from (select code_cipher c from auth_identity"
                        + " where user_id = ? and provider = 'personal_code') t) where user_id = ? and provider = 'personal_code'",
                b,
                a);

        assertThatThrownBy(() -> cipher.open(a, sealedOf(a)))
                .isInstanceOf(PersonalCodeUnreadableException.class)
                .extracting(e -> ((PersonalCodeUnreadableException) e).reason())
                .isEqualTo(PersonalCodeUnreadableException.Reason.TAMPERED);
    }

    @Test
    void 암호문과_키_버전은_한쪽만_있을_수_없다() {
        // V23 CHECK ck_auth_identity_code_cipher_pair — 앱 밖에서 한 칸만 바꾸는 쓰기를 DB가 막는다. MySQL CHECK 위반(3819)은 Spring이 분류하지
        // 않아 제약 이름으로 확인
        long a = enrolledWithCode("가나", "1111");

        assertThatThrownBy(() -> jdbc.update(
                        "update auth_identity set code_key_version = null where user_id = ? and provider = 'personal_code'",
                        a))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ck_auth_identity_code_cipher_pair");
        assertThatThrownBy(() -> jdbc.update(
                        "update auth_identity set code_cipher = null where user_id = ? and provider = 'personal_code'",
                        a))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ck_auth_identity_code_cipher_pair");
        long b = data.student(academyId, "마바");
        assertThatThrownBy(() -> jdbc.update(
                        "insert into auth_identity (user_id, provider, identifier, code_cipher) values (?, 'personal_code', ?, ?)",
                        b,
                        hasher.hash(academyId, "3333"),
                        new byte[32]))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ck_auth_identity_code_cipher_pair");
    }

    private long enrolledWithCode(String name, String code) {
        long id = data.student(academyId, name);
        data.enroll(classId, id);
        MvcTestResult result = post(
                "/api/v1/teacher/students/" + id + "/personal-code/regenerate", "{\"personalCode\":\"" + code + "\"}");
        assertThat(result).hasStatusOk();
        entityManager.flush();
        return id;
    }

    /** ① 암호문·버전이 있고 ② 복호화 값의 HMAC == 저장 해시 ③ 복호화 값 == 응답 평문 */
    private void assertStoredTogether(long studentId, String plain) {
        entityManager.flush();
        Map<String, Object> row = jdbc.queryForMap(
                "select identifier, code_cipher, code_key_version from auth_identity where user_id = ? and provider = 'personal_code'",
                studentId);
        assertThat(row.get("code_cipher")).isNotNull();
        assertThat(row.get("code_key_version")).isNotNull();
        String opened = cipher.open(studentId, sealedOf(studentId));
        assertThat(opened).isEqualTo(plain);
        assertThat(hasher.hash(academyId, opened)).isEqualTo(row.get("identifier"));
    }

    private SealedCode sealedOf(long studentId) {
        Map<String, Object> row = jdbc.queryForMap(
                "select code_cipher, code_key_version from auth_identity where user_id = ? and provider = 'personal_code'",
                studentId);
        return new SealedCode((byte[]) row.get("code_cipher"), ((Number) row.get("code_key_version")).intValue());
    }

    private byte[] cipherBytes(long studentId) {
        entityManager.flush();
        return sealedOf(studentId).bytes();
    }

    private MvcTestResult post(String uri, String body) {
        var request = mvc.post()
                .uri(uri)
                .cookie(cookies.access(adminId, UserRole.ADMIN, academyId), AuthCookieSupport.csrf())
                .header(AuthCookieSupport.CSRF_HEADER, AuthCookieSupport.CSRF_VALUE);
        if (body != null) {
            request = request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return request.exchange();
    }

    private static <T> T read(MvcTestResult result, String path) throws Exception {
        return JsonPath.read(result.getResponse().getContentAsString(), path);
    }
}
