package com.jglearning.jg4seasons.clazz;

import com.jglearning.jg4seasons.clazz.api.ClassPreviews;
import com.jglearning.jg4seasons.infra.web.error.ApiException;
import com.jglearning.jg4seasons.infra.web.error.CommonErrorCode;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class ClassPreviewService implements ClassPreviews {

    private final ClassRepository classes;
    private final ClassPreviewRepository previews;

    ClassPreviewService(ClassRepository classes, ClassPreviewRepository previews) {
        this.classes = classes;
        this.previews = previews;
    }

    @Override
    public void lockClass(long academyId, long classId) {
        classes.findByAcademyIdAndIdForUpdate(academyId, classId)
                .orElseThrow(() -> new ApiException(CommonErrorCode.NOT_FOUND, "반을 찾을 수 없어요"));
    }

    @Override
    public Optional<Long> studentOf(long academyId, long classId, long ownerId) {
        return previews.findByAcademyIdAndClassIdAndOwnerIdForUpdate(academyId, classId, ownerId)
                .map(ClassPreview::getStudentId);
    }

    @Override
    public void attach(long academyId, long classId, long ownerId, long studentId) {
        previews.save(ClassPreview.of(academyId, classId, ownerId, studentId));
    }

    @Override
    public long replace(long academyId, long classId, long ownerId, long newStudentId) {
        ClassPreview preview = previews.findByAcademyIdAndClassIdAndOwnerIdForUpdate(academyId, classId, ownerId)
                .orElseThrow(() -> new IllegalStateException("미리보기 소속이 없다: class " + classId + " owner " + ownerId));
        return preview.replaceStudent(newStudentId);
    }
}
