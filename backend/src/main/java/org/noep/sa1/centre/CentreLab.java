package org.noep.sa1.centre;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "centre_lab")
public class CentreLab {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long centreId;
    private String labCode;
    private int seats;
    private boolean active;
}
