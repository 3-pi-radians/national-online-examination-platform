package org.noep.sa3.delivery.edge;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "cbt_release_key")
public class ReleaseKeyRecord {
    @Id
    private String ceremonyRef;
    private String keySha256;
    private byte[] wrappedIv;
    private byte[] wrappedKey;
    private Instant receivedAt;
}
