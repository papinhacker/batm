package ru.vtb.selftest.db.entity.selftest_pg_invalid;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.UUID;

/**
 * Нарочно неверный маппинг таблицы selftest.selftest_record: колонки 'stauts' нет, amount в БД numeric, а не integer.
 */
@Entity
@Table(name = "selftest_record", schema = "selftest")
public class SelftestRecordWrong {

    @Id
    @Column(name = "id")
    private UUID id;

    @Column(name = "stauts")
    private String status;

    @Column(name = "amount")
    private Integer amount;
}
