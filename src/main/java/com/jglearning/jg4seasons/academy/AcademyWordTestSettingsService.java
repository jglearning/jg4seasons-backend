package com.jglearning.jg4seasons.academy;

import com.jglearning.jg4seasons.academy.api.AcademyWordTestSettings;
import com.jglearning.jg4seasons.academy.api.WordTestClassScope;
import com.jglearning.jg4seasons.academy.api.WordTestGrading;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@Service
@Transactional(propagation = Propagation.MANDATORY)
class AcademyWordTestSettingsService implements AcademyWordTestSettings {

    private final AcademyRepository academies;
    private final JsonMapper jsonMapper;

    AcademyWordTestSettingsService(AcademyRepository academies, JsonMapper jsonMapper) {
        this.academies = academies;
        this.jsonMapper = jsonMapper;
    }

    @Override
    public void replace(long academyId, boolean enabled, WordTestGrading grading, WordTestClassScope.Only classIds) {
        Objects.requireNonNull(grading, "grading");
        Objects.requireNonNull(classIds, "classIds");
        Academy academy =
                academies.findById(academyId).orElseThrow(() -> new IllegalStateException("학원이 없다: " + academyId));
        ObjectNode settings = settingsOf(academy, academyId);
        featuresOf(settings, academyId).put("wordTest", enabled);
        ObjectNode wordTest = jsonMapper.createObjectNode();
        wordTest.put(WordTestSettingKeys.GRADING, grading.value());
        ArrayNode ids = wordTest.putArray(WordTestSettingKeys.CLASS_IDS);
        classIds.classIds().stream().sorted().forEach(ids::add);
        settings.set("wordTest", wordTest);
        academy.replaceSettings(jsonMapper.writeValueAsString(settings));
        // 같은 트랜잭션의 다음 읽기(응답 조립, JDBC 조회)가 바뀐 값을 보게 바로 쓴다
        academies.saveAndFlush(academy);
    }

    /** 읽기(AcademyDirectoryService.settingsOf)와 같은 정책: 비어 있으면 새 객체, 객체가 아니면 데이터 오류 */
    private ObjectNode settingsOf(Academy academy, long academyId) {
        if (academy.getSettings() == null) {
            return jsonMapper.createObjectNode();
        }
        JsonNode settings = jsonMapper.readTree(academy.getSettings());
        if (!(settings instanceof ObjectNode object)) {
            throw new IllegalStateException("학원 settings가 객체가 아니다: " + academyId);
        }
        return object;
    }

    /** 읽기(feature)와 같은 정책: 없거나 JSON null이면 꺼짐 = 새 객체, 그 밖 비객체는 데이터 오류 */
    private static ObjectNode featuresOf(ObjectNode settings, long academyId) {
        JsonNode features = settings.get("features");
        if (features == null || features.isNull()) {
            return settings.putObject("features");
        }
        if (!(features instanceof ObjectNode object)) {
            throw new IllegalStateException("학원 settings.features가 객체가 아니다: " + academyId);
        }
        return object;
    }
}
