package org.noep.sa3.delivery.edge;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface PaperBundleRepository extends JpaRepository<PaperBundle, Long> {
    Optional<PaperBundle> findByBundleRef(String ref);

    List<PaperBundle> findByCeremonyRef(String ref);

    List<PaperBundle> findByExamCodeAndCentreCityIgnoreCaseAndShiftCodeOrderByIdDesc(String exam, String city, String shift);

    List<PaperBundle> findAllByOrderByIdDesc();
}
