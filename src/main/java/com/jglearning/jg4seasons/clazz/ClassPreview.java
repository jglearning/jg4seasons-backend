package com.jglearning.jg4seasons.clazz;

import com.jglearning.jg4seasons.infra.persistence.AcademyScoped;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 반 미리보기 소속(class_preview, ADR 0047). 교사·관리자(owner) × 반마다 한 행, student_id = 지금 미리보기 학생. */
@Entity
@Table(name = "class_preview")
public class ClassPreview implements AcademyScoped {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "academy_id", nullable = false)
    private Long academyId;

    @Column(name = "class_id", nullable = false)
    private Long classId;

    @Column(name = "owner_id", nullable = false)
    private Long ownerId;

    @Column(name = "student_id", nullable = false)
    private Long studentId;

    protected ClassPreview() {}

    static ClassPreview of(long academyId, long classId, long ownerId, long studentId) {
        ClassPreview preview = new ClassPreview();
        preview.academyId = academyId;
        preview.classId = classId;
        preview.ownerId = ownerId;
        preview.studentId = studentId;
        return preview;
    }

    /** 처음부터 다시: 새 미리보기 학생으로 바꾸고 옛 학생 id를 돌려준다 */
    long replaceStudent(long newStudentId) {
        long old = studentId;
        studentId = newStudentId;
        return old;
    }

    @Override
    public Long getAcademyId() {
        return academyId;
    }

    public Long getClassId() {
        return classId;
    }

    public Long getStudentId() {
        return studentId;
    }
}
