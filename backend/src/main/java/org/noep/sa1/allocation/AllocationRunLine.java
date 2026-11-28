package org.noep.sa1.allocation;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "allocation_run_line")
public class AllocationRunLine {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long runId;
    private Long applicationId;
    private String outcome;
    private Integer preferenceRank;
    private String city;
    private Long centreId;
    private Long labId;
    private Long shiftId;
    private Integer seatNo;
    private Integer distanceKm;
    private String reason;
}
