package ru.vtb.selftest.db.entity.selftest_pg.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.io.Serializable;
import java.util.UUID;

/**
 * Составной ключ (как генерирует JPA Buddy: @Embeddable + @EmbeddedId).
 */
@Getter
@Setter
@NoArgsConstructor
@EqualsAndHashCode
@Embeddable
public class SelftestAuditId implements Serializable {

    @Column(name = "record_id", nullable = false)
    private UUID recordId;

    @Column(name = "seq", nullable = false)
    private Integer seq;

    public SelftestAuditId(UUID recordId, Integer seq) {
        this.recordId = recordId;
        this.seq = seq;
    }
}
