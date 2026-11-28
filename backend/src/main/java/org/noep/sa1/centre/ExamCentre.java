package org.noep.sa1.centre;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "exam_centre")
public class ExamCentre {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String centreCode;
    private String name;
    private String address;
    private String city;
    private String state;
    private String pinCode;
    private String contactPerson;
    private String contactPhone;
    private String contactEmail;
    private String status;
    private String remarks;
    private String createdBy;
    private Instant createdAt;
    private Instant updatedAt;
    @Version
    private long version;
}
