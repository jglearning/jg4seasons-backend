package com.jglearning.jg4seasons.academy;

import com.jglearning.jg4seasons.academy.api.AcademyDirectory;
import com.jglearning.jg4seasons.academy.api.WordTestClassScope;
import com.jglearning.jg4seasons.academy.api.WordTestGrading;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
@Transactional(readOnly = true)
class AcademyDirectoryService implements AcademyDirectory {

    static final ZoneId DEFAULT_ZONE = ZoneId.of("Asia/Seoul");

    private final AcademyRepository academies;
    private final JsonMapper jsonMapper;

    AcademyDirectoryService(AcademyRepository academies, JsonMapper jsonMapper) {
        this.academies = academies;
        this.jsonMapper = jsonMapper;
    }

    @Override
    public String nameOf(long academyId) {
        return academies
                .findById(academyId)
                .map(Academy::getName)
                .orElseThrow(() -> new IllegalStateException("학원이 없다: " + academyId));
    }

    @Override
    public boolean licenseEnforced(long academyId) {
        return academies
                .findById(academyId)
                .map(Academy::isLicenseEnforced)
                .orElseThrow(() -> new IllegalStateException("학원이 없다: " + academyId));
    }

    @Override
    public boolean isActive(long academyId) {
        return academies.findById(academyId).map(Academy::isActive).orElse(false);
    }

    @Override
    public ZoneId zoneOf(long academyId) {
        JsonNode settings = settingsOf(academyId);
        if (settings == null) {
            return DEFAULT_ZONE;
        }
        JsonNode timezone = settings.get("timezone");
        if (timezone == null || timezone.isNull()) {
            return DEFAULT_ZONE;
        }
        if (!timezone.isString()) {
            throw new IllegalStateException("학원 타임존이 문자열이 아니다: " + academyId);
        }
        try {
            return ZoneId.of(timezone.asString());
        } catch (DateTimeException e) {
            throw new IllegalStateException("학원 타임존이 잘못됐다: " + academyId, e);
        }
    }

    @Override
    public boolean wordTestEnabled(long academyId) {
        return feature(academyId, "wordTest");
    }

    @Override
    public WordTestGrading wordTestGrading(long academyId) {
        JsonNode settings = settingsOf(academyId);
        if (settings == null) {
            return WordTestGrading.SELF;
        }
        // 운영은 SQL로 직접 넣는다 — 값 오타("AI")·형식 오류를 기본값(self)으로 조용히 넘기지 않는다(feature()와 같은 정책).
        // wordTest 안 열쇠 오타("Grading")는 wordTestObject가 거부. 바깥 열쇠 오타("wordtest")는 "없음"과 구분할 수 없어 운영 설정 절차에서 확인
        JsonNode wordTest = wordTestObject(settings, academyId);
        if (wordTest == null) {
            return WordTestGrading.SELF;
        }
        JsonNode grading = wordTest.get("grading");
        if (grading == null || grading.isNull()) {
            return WordTestGrading.SELF;
        }
        if (!grading.isString()) {
            throw new IllegalStateException("학원 settings.wordTest.grading이 문자열이 아니다: " + academyId);
        }
        try {
            return WordTestGrading.fromValue(grading.asString());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("학원 settings.wordTest.grading이 self·ai가 아니다: " + academyId, e);
        }
    }

    /** settings.wordTest 안의 열쇠. 이 밖의 열쇠는 오타로 보고 거부 — classIds 오타가 "학원 전체"로 읽히면 동의 없는 반이 열린다(#127 리뷰 1) */
    private static final Set<String> WORD_TEST_KEYS = Set.of("grading", "classIds");

    /** settings.wordTest 객체. 없거나 null이면 null, 객체가 아니거나 모르는 열쇠가 있으면 IllegalStateException */
    private static JsonNode wordTestObject(JsonNode settings, long academyId) {
        JsonNode wordTest = settings.get("wordTest");
        if (wordTest == null || wordTest.isNull()) {
            return null;
        }
        if (!wordTest.isObject()) {
            throw new IllegalStateException("학원 settings.wordTest가 객체가 아니다: " + academyId);
        }
        for (String key : wordTest.propertyNames()) {
            if (!WORD_TEST_KEYS.contains(key)) {
                throw new IllegalStateException("학원 settings.wordTest에 모르는 열쇠가 있다: " + academyId + " " + key);
            }
        }
        return wordTest;
    }

    @Override
    public WordTestClassScope wordTestClassScope(long academyId) {
        JsonNode settings = settingsOf(academyId);
        if (settings == null) {
            return new WordTestClassScope.All();
        }
        JsonNode wordTest = wordTestObject(settings, academyId);
        if (wordTest == null) {
            return new WordTestClassScope.All();
        }
        JsonNode classIds = wordTest.get("classIds");
        if (classIds == null || classIds.isNull()) {
            return new WordTestClassScope.All();
        }
        // 동의를 받은 반만 여는 설정 — 형식 실수를 "학원 전체"로 넘기면 동의 없는 반이 열린다
        if (!classIds.isArray()) {
            throw new IllegalStateException("학원 settings.wordTest.classIds가 배열이 아니다: " + academyId);
        }
        Set<Long> ids = new LinkedHashSet<>();
        for (JsonNode id : classIds) {
            if (!id.isIntegralNumber()) {
                throw new IllegalStateException("학원 settings.wordTest.classIds에 정수가 아닌 값이 있다: " + academyId);
            }
            ids.add(id.asLong());
        }
        return new WordTestClassScope.Only(ids);
    }

    @Override
    public boolean talkEnabled(long academyId) {
        return feature(academyId, "talk");
    }

    @Override
    public boolean talkEntitled(long academyId) {
        return feature(academyId, "talkEntitled");
    }

    /** settings.features.{key}가 JSON true인가. 없음·null·false는 꺼짐, 불리언이 아니면 IllegalStateException */
    private boolean feature(long academyId, String key) {
        JsonNode settings = settingsOf(academyId);
        if (settings == null) {
            return false;
        }
        JsonNode features = settings.get("features");
        if (features == null || features.isNull()) {
            return false;
        }
        // 운영은 SQL로 직접 켠다 — 형식 실수를 "꺼짐"으로 조용히 넘기지 않는다(settings가 객체가 아닐 때와 같은 정책)
        if (!features.isObject()) {
            throw new IllegalStateException("학원 settings.features가 객체가 아니다: " + academyId);
        }
        JsonNode value = features.get(key);
        if (value == null || value.isNull()) {
            return false;
        }
        if (!value.isBoolean()) {
            throw new IllegalStateException("학원 settings.features." + key + "가 true·false가 아니다: " + academyId);
        }
        return value.booleanValue();
    }

    /** settings JSON 객체, 비어 있으면 null. 없는 학원·객체가 아닌 settings는 IllegalStateException */
    private JsonNode settingsOf(long academyId) {
        Academy academy =
                academies.findById(academyId).orElseThrow(() -> new IllegalStateException("학원이 없다: " + academyId));
        if (academy.getSettings() == null) {
            return null;
        }
        JsonNode settings = jsonMapper.readTree(academy.getSettings());
        if (!settings.isObject()) {
            throw new IllegalStateException("학원 settings가 객체가 아니다: " + academyId);
        }
        return settings;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockForAdminWrite(long academyId) {
        academies.lockById(academyId);
    }

    @Override
    public Optional<Long> findIdBySlug(String slug) {
        return academies.findBySlug(slug).map(Academy::getId);
    }
}
