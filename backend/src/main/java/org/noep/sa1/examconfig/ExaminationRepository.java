package org.noep.sa1.examconfig;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ExaminationRepository extends JpaRepository<Examination, Long> {
    Optional<Examination> findByCode(String code);

    List<Examination> findByPublishedTrueOrderByApplicationCloseAtAsc();

    List<Examination> findAllByOrderByCreatedAtDesc();

    List<Examination> findBySeriesCode(String seriesCode);
}
