package ru.vtb.selftest.db.entity.selftest_pg.audit;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/**
 * Тестовая entity в подпакете, с составным ключом.
 */
@Getter
@Setter
@Entity
@Table(name = "selftest_audit", schema = "selftest")
public class SelftestAudit {

    @EmbeddedId
    private SelftestAuditId id;

    @Column(name = "note", length = 100)
    private String note;
}
