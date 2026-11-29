package org.noep.sa4.evaluation.data;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ItemRepository extends JpaRepository<Item, Long> {
    List<Item> findBySheetIdOrderByIdAsc(Long sheetId);

    Optional<Item> findBySheetIdAndQuestionKey(Long sheetId, String key);

    List<Item> findBySheetIdAndMode(Long sheetId, String mode);
}
