package ru.vtb.selftest.db.entity.selftest_pg_invalid;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Entity таблицы, которой в БД нет.
 */
@Entity
@Table(name = "no_such_table", schema = "selftest")
public class SelftestMissingTable {

    @Id
    @Column(name = "id")
    private Long id;
}
