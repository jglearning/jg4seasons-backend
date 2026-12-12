package com.jglearning.jg4seasons.academy;

import com.jglearning.jg4seasons.academy.api.AcademyOpening;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface AcademyRepository extends Repository<Academy, Long> {

    Optional<Academy> findById(Long id);

    Optional<Academy> findBySlug(String slug);

    /** 첫 학원 부트스트랩: 학원이 하나도 없는지 */
    long count();

    Academy save(Academy academy);

    /** 운영자 학원 만들기: slug 유일 키 위반을 이 자리에서 드러내려고 바로 flush. 단어시험 설정 쓰기: 같은 트랜잭션의 다음 읽기가 바뀐 값을 보게 */
    Academy saveAndFlush(Academy academy);

    /** 운영자 학원 목록 */
    List<Academy> findAllByOrderByIdAsc();

    /** 일별 사용량 저장: 모든 학원(정지 포함)과 만든 시각. 값은 DB에서 바로 읽는다(영속성 컨텍스트의 엔티티를 거치지 않음) */
    @Query(
            "select new com.jglearning.jg4seasons.academy.api.AcademyOpening(a.id, a.createdAt) from Academy a order by a.id")
    List<AcademyOpening> findOpenings();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a.id from Academy a where a.id = :id")
    Optional<Long> lockById(@Param("id") Long id);
}
