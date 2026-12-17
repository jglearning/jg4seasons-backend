package com.jglearning.jg4seasons.auth;

import com.jglearning.jg4seasons.auth.api.PreviewAccounts;
import com.jglearning.jg4seasons.infra.persistence.AcademyScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.DynamicUpdate;

/** 사용자(학생·교사·관리자). 개인정보는 이름·학교·학년만(학교·학년은 학생만 쓴다). */
@Entity
@Table(name = "`user`")
@DynamicUpdate // 바뀐 칸만 UPDATE: 로그인(last_login_at)이 읽은 뒤 커밋된 퇴원·비활성화·이름 변경을 옛 값으로 되돌리지 않게(ADR 0057 보강)
public class User implements AcademyScoped {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 시스템 관리자는 null */
    @Column(name = "academy_id")
    private Long academyId;

    @Convert(converter = UserRole.DbConverter.class)
    @Column(nullable = false, columnDefinition = "enum('student','teacher','admin','superadmin','preview_student')")
    private UserRole role;

    @Column(nullable = false)
    private String name;

    /** 학생만. 없으면 null */
    private String school;

    /** 학생만(예: 중1). 없으면 null */
    private String grade;

    @Convert(converter = UserStatus.DbConverter.class)
    @Column(nullable = false, columnDefinition = "enum('active','inactive')")
    private UserStatus status;

    @Column(name = "last_login_at")
    private Instant lastLoginAt;

    /**
     * 학생 퇴원 시각·퇴원시킨 사람(ADR 0057). 쓰기는 UserRepository의 조건부 UPDATE만 — 엔티티에는 쓰기 메서드를 두지 않는다. 엔티티로 바꾸지 않으니
     * 바뀐 칸만 쓰는 UPDATE(@DynamicUpdate)에 들어가지 않는다
     */
    @Column(name = "deactivated_at")
    private Instant deactivatedAt;

    @Column(name = "deactivated_by")
    private Long deactivatedBy;

    protected User() {}

    /** 교사·관리자(관리자 API가 만든다) */
    static User staff(long academyId, String name, UserRole role) {
        if (role != UserRole.TEACHER && role != UserRole.ADMIN) {
            throw new IllegalArgumentException("교사·관리자만 만든다: " + role);
        }
        User user = new User();
        user.academyId = academyId;
        user.role = role;
        user.name = name;
        user.status = UserStatus.ACTIVE;
        return user;
    }

    /** 운영자(학원 없음, ADR 0032). 설정값 부트스트랩만 만든다 */
    static User operator(String name) {
        User user = new User();
        user.role = UserRole.SUPERADMIN;
        user.name = name;
        user.status = UserStatus.ACTIVE;
        return user;
    }

    /** 학생(관리자 명단 등록). 값은 StudentAccountService가 정리해 넘긴다 */
    static User student(long academyId, String name, String school, String grade) {
        User user = new User();
        user.academyId = academyId;
        user.role = UserRole.STUDENT;
        user.name = name;
        user.school = school;
        user.grade = grade;
        user.status = UserStatus.ACTIVE;
        return user;
    }

    /** 미리보기 학생(ADR 0047). 개인 코드 없음 — 들어가기는 교사 화면에서만(#113) */
    static User previewStudent(long academyId) {
        User user = new User();
        user.academyId = academyId;
        user.role = UserRole.PREVIEW_STUDENT;
        user.name = PREVIEW_STUDENT_NAME;
        user.status = UserStatus.ACTIVE;
        return user;
    }

    /** 미리보기 학생 이름. 학생 화면 위쪽에 표시 */
    static final String PREVIEW_STUDENT_NAME = PreviewAccounts.STUDENT_NAME;

    void changeSchool(String school) {
        this.school = school;
    }

    void changeGrade(String grade) {
        this.grade = grade;
    }

    void rename(String name) {
        this.name = name;
    }

    /** 직원·미리보기 학생만. 학생 상태는 퇴원 칸과 함께 UserRepository.withdrawStudent·reinstateStudent로만(ADR 0057) */
    void changeStatus(UserStatus status) {
        if (role == UserRole.STUDENT) {
            throw new IllegalStateException("학생 상태는 withdrawStudent·reinstateStudent로 바꾼다");
        }
        this.status = status;
    }

    public void recordLogin(Instant at) {
        this.lastLoginAt = at;
    }

    public boolean isActive() {
        return status == UserStatus.ACTIVE;
    }

    public Long getId() {
        return id;
    }

    @Override
    public Long getAcademyId() {
        return academyId;
    }

    public UserRole getRole() {
        return role;
    }

    public String getName() {
        return name;
    }

    public String getSchool() {
        return school;
    }

    public String getGrade() {
        return grade;
    }

    public UserStatus getStatus() {
        return status;
    }

    public Instant getLastLoginAt() {
        return lastLoginAt;
    }

    public Instant getDeactivatedAt() {
        return deactivatedAt;
    }

    public Long getDeactivatedBy() {
        return deactivatedBy;
    }
}
