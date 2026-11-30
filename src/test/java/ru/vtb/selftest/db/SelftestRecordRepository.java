package ru.vtb.selftest.db;

import ru.vtb.core.db.BaseRepository;
import ru.vtb.core.db.DbSessionFactory;
import ru.vtb.core.db.Where;
import ru.vtb.selftest.db.entity.selftest_pg.SelftestRecord;

import java.util.List;
import java.util.UUID;

/**
 * Репозиторий тестовой entity — так же пишутся репозитории реальных таблиц (только с конструктором по Database).
 */
public class SelftestRecordRepository extends BaseRepository<SelftestRecord, UUID> {

    public SelftestRecordRepository(DbSessionFactory factory) {
        super(factory, SelftestRecord.class);
    }

    public List<SelftestRecord> findByStatus(String status) {
        return findAll(Where.of("status = :status", "status", status));
    }
}
