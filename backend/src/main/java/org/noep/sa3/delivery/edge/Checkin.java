package org.noep.sa3.delivery.edge;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "cbt_checkin")
public class Checkin {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String allocationRef;
    private String admitCardNo;
    private String applicationNo;
    private Long candidateId;
    private String neid;
    private String candidateName;
    private String examCode;
    private String examName;
    private String centreCode;
    private String centreCity;
    private String labCode;
    private String seatLabel;
    private String shiftCode;
    private Instant shiftStartsAt;
    private int durationMinutes;
    private String identityMethod;
    private String identityRef;
    private boolean late;
    private String checkedInBy;
    private Instant checkedInAt;
}
