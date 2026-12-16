package com.jglearning.jg4seasons.auth;

import com.jglearning.jg4seasons.infra.persistence.AcademyScopedRepository;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends AcademyScopedRepository<User, Long> {

    Optional<User> findByAcademyIdAndId(Long academyId, Long id);

    List<User> findByAcademyIdAndRoleOrderByIdAsc(Long academyId, UserRole role);

    List<User> findByAcademyIdAndRoleInOrderByIdAsc(Long academyId, Collection<UserRole> roles);

    /**
     * 사용자 행을 잠그고 읽는다(SELECT … FOR UPDATE). 같은 교사 계정을 동시에 바꾸는 요청을 줄 세운다 — 담당 반 교체(delete → insert)가 동시에
     * 돌면 MySQL gap lock 교착으로 500이 났다
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.academyId = :academyId and u.id = :id")
    Optional<User> findByAcademyIdAndIdForUpdate(@Param("academyId") Long academyId, @Param("id") Long id);

    /** 학생 명단(이름 순, 같으면 id 순). 학원 밖 id는 빠진다 */
    List<User> findByAcademyIdAndRoleAndIdInOrderByNameAscIdAsc(Long academyId, UserRole role, Collection<Long> ids);

    /** 이름 부분 일치. Containing은 Spring Data가 %·_를 이스케이프한다(글자 그대로 — 결정 E) */
    List<User> findTop50ByAcademyIdAndRoleAndNameContainingOrderByNameAscIdAsc(
            Long academyId, UserRole role, String namePart);

    /** 위 찾기를 ids 안으로 좁힌 것. 빈 ids는 부르는 쪽이 거른다 */
    List<User> findTop50ByAcademyIdAndRoleAndNameContainingAndIdInOrderByNameAscIdAsc(
            Long academyId, UserRole role, String namePart, Collection<Long> ids);

    @Query("select u.id from User u where u.academyId = :academyId and u.role = :role")
    List<Long> findIdsByAcademyIdAndRole(@Param("academyId") Long academyId, @Param("role") UserRole role);

    /** 이름이 정확히 같은 사용자(역할·상태로 거름), id 순 */
    List<User> findByAcademyIdAndRoleAndStatusAndNameInOrderByIdAsc(
            Long academyId, UserRole role, UserStatus status, Collection<String> names);

    /**
     * 학생 퇴원(ADR 0057): 활성 학생일 때만 상태와 퇴원 시각·퇴원시킨 사람을 한 번에 바꾼다. 바뀐 행 수(0 또는 1) — 0이면 이미 퇴원(처음 시각·행위자 유지).
     * flush로 앞서 바꾼 이름 등을 먼저 쓰고, clear로 옛 상태 엔티티를 버린다(부르는 쪽이 다시 읽는다). updated_at은 DB가 갱신
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update User u set u.status = com.jglearning.jg4seasons.auth.UserStatus.INACTIVE,"
            + " u.deactivatedAt = :at, u.deactivatedBy = :by"
            + " where u.academyId = :academyId and u.id = :id"
            + " and u.role = com.jglearning.jg4seasons.auth.UserRole.STUDENT"
            + " and u.status = com.jglearning.jg4seasons.auth.UserStatus.ACTIVE")
    int withdrawStudent(
            @Param("academyId") Long academyId, @Param("id") Long id, @Param("at") Instant at, @Param("by") Long by);

    /** 학생 되살리기(ADR 0057): 퇴원 학생일 때만 활성으로 바꾸고 퇴원 칸을 비운다. 바뀐 행 수(0 또는 1). flush·clear는 withdrawStudent와 같음 */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update User u set u.status = com.jglearning.jg4seasons.auth.UserStatus.ACTIVE,"
            + " u.deactivatedAt = null, u.deactivatedBy = null"
            + " where u.academyId = :academyId and u.id = :id"
            + " and u.role = com.jglearning.jg4seasons.auth.UserRole.STUDENT"
            + " and u.status = com.jglearning.jg4seasons.auth.UserStatus.INACTIVE")
    int reinstateStudent(@Param("academyId") Long academyId, @Param("id") Long id);

    /**
     * 퇴원생 목록(ADR 0057): 그 학원 퇴원 학생(미리보기 학생·직원 제외). 퇴원 최근 순, 같은 시각은 id 역순, 시각 없음(감사 기록 없던 옛 퇴원생)은 맨 뒤
     */
    @Query("select u from User u where u.academyId = :academyId"
            + " and u.role = com.jglearning.jg4seasons.auth.UserRole.STUDENT"
            + " and u.status = com.jglearning.jg4seasons.auth.UserStatus.INACTIVE"
            + " order by case when u.deactivatedAt is null then 1 else 0 end, u.deactivatedAt desc, u.id desc")
    List<User> findWithdrawnStudents(@Param("academyId") Long academyId, Pageable pageable);

    @Query("select count(u) from User u where u.academyId = :academyId"
            + " and u.role = com.jglearning.jg4seasons.auth.UserRole.STUDENT"
            + " and u.status = com.jglearning.jg4seasons.auth.UserStatus.INACTIVE")
    long countWithdrawnStudents(@Param("academyId") Long academyId);

    /** 학원 안 사용자 묶음(순서 없음). 학원 밖 id는 빠진다 */
    List<User> findByAcademyIdAndIdIn(Long academyId, Collection<Long> ids);

    User save(User user);
}
