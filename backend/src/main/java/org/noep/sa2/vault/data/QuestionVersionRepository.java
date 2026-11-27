package org.noep.sa2.vault.data;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface QuestionVersionRepository extends JpaRepository<QuestionVersion, Long> {
    List<QuestionVersion> findByQuestionIdOrderByVersionNoAsc(Long questionId);

    Optional<QuestionVersion> findByQuestionIdAndVersionNo(Long questionId, int versionNo);

    List<QuestionVersion> findByStatusInOrderBySubmittedAtAsc(Collection<QuestionStatus> statuses);

    List<QuestionVersion> findByStatus(QuestionStatus status);

    List<QuestionVersion> findByIdIn(Collection<Long> ids);
}
