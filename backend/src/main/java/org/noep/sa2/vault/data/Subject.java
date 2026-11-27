package org.noep.sa2.vault.data;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

/** Table pv_subject (SA2 data layer). */
@Getter
@Setter
@Entity
@Table(name = "pv_subject")
public class Subject {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String code;
    private String name;
}
