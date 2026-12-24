package com.jglearning.jg4seasons.clazz;

import com.jglearning.jg4seasons.clazz.api.ClassStatus;
import com.jglearning.jg4seasons.infra.persistence.AcademyScopedRepository;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface ClassRepository extends AcademyScopedRepository<Clazz, Long> {

    Optional<Clazz> findByAcademyIdAndId(Long academyId, Long id);

    List<Clazz> findByAcademyIdOrderBySortOrderAscIdAsc(Long academyId);

    List<Clazz> findByAcademyIdAndIdIn(Long academyId, Collection<Long> ids);

    List<Clazz> findByAcademyIdAndStatusOrderBySortOrderAscIdAsc(Long academyId, ClassStatus status);

    /** 같은 반의 동시 변경(이름·상태·코드 재발급·담당 교사)을 줄 세운다 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Clazz c where c.academyId = :academyId and c.id = :id")
    Optional<Clazz> findByAcademyIdAndIdForUpdate(@Param("academyId") Long academyId, @Param("id") Long id);

    /**
     * 수업 요일(7자 비트 문자열)의 잠금 읽기. 반 행을 잠근 뒤 진도표 편집이 쓴다(ADR 0059) — 잠금 조회는 이 트랜잭션이 먼저 읽어 둔 반 엔티티를 새로 고치지 않고, 일반 읽기는
     * 스냅숏이라, 그사이 커밋된 요일 변경은 잠금 읽기로만 보인다
     */
    @Query(
            value = "select weekdays from `class` where academy_id = :academyId and id = :id for update",
            nativeQuery = true)
    Optional<String> findWeekdaysForUpdate(@Param("academyId") Long academyId, @Param("id") Long id);

    /**
     * 그 학원 반(상태 무관)의 가장 큰 순서 값, 반이 없으면 0. 새 반의 자리(+ 1)를 정할 때 쓴다(ADR 0061) — 학원 잠금 뒤의 읽기여야 동시 생성·순서 저장과 겹치지
     * 않는다
     */
    @Query("select coalesce(max(c.sortOrder), 0) from Clazz c where c.academyId = :academyId")
    int maxSortOrder(@Param("academyId") Long academyId);

    Clazz save(Clazz clazz);
}
