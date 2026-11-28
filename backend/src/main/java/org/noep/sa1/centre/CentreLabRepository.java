package org.noep.sa1.centre;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface CentreLabRepository extends JpaRepository<CentreLab, Long> {
    List<CentreLab> findByCentreIdOrderByLabCodeAsc(Long centreId);

    List<CentreLab> findByCentreIdIn(Collection<Long> centreIds);
}
