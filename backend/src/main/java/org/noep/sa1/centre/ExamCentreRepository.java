package org.noep.sa1.centre;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ExamCentreRepository extends JpaRepository<ExamCentre, Long> {
    Optional<ExamCentre> findByCentreCode(String code);

    List<ExamCentre> findAllByOrderByCityAscCentreCodeAsc();

    List<ExamCentre> findByStatus(String status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from ExamCentre c where c.id = :id")
    Optional<ExamCentre> lockById(@Param("id") Long id);
}
