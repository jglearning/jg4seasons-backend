package com.jglearning.jg4seasons.clazz;

import com.jglearning.jg4seasons.infra.persistence.AcademyScopedRepository;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface ClassPreviewRepository extends AcademyScopedRepository<ClassPreview, Long> {

    /** 학생 쪽 소속 조회(currentClasses). student_id는 UNIQUE라 많아야 한 행 */
    Optional<ClassPreview> findByAcademyIdAndStudentId(Long academyId, Long studentId);

    /**
     * 잠금 읽기. 범위 확인(일반 읽기)이 잠금 전에 스냅숏을 잡으므로, 일반 읽기로 찾으면 다른 요청이 먼저 커밋한 행을 못 보고 하나 더 만들려다 UNIQUE에 걸린다
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from ClassPreview p where p.academyId = :academyId and p.classId = :classId"
            + " and p.ownerId = :ownerId")
    Optional<ClassPreview> findByAcademyIdAndClassIdAndOwnerIdForUpdate(
            @Param("academyId") Long academyId, @Param("classId") Long classId, @Param("ownerId") Long ownerId);

    ClassPreview save(ClassPreview preview);
}
