package ru.vtb.selftest.db.entity.selftest_pg;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Тестовая entity (в стиле JPA Buddy: jakarta.persistence + Lombok). Таблицу создаёт SQL-скрипт теста.
 */
@Getter
@Setter
@Entity
@Table(name = "selftest_record", schema = "selftest")
public class SelftestRecord {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Column(name = "amount", precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "active")
    private Boolean active;
}
