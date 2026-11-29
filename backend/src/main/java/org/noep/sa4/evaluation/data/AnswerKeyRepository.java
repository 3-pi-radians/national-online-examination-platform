package org.noep.sa4.evaluation.data;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AnswerKeyRepository extends JpaRepository<AnswerKey, Long> {
    Optional<AnswerKey> findByKeyRef(String ref);

    List<AnswerKey> findByExamCodeOrderByPaperRefAscSetLabelAscVersionNoDesc(String examCode);

    List<AnswerKey> findByExamCodeAndPaperRefAndPaperVersionAndSetLabelOrderByVersionNoDesc(String exam, String paperRef, int paperVersion, String set);

    List<AnswerKey> findAllByOrderByCreatedAtDesc();

    boolean existsBySa2ExportRef(String ref);
}
