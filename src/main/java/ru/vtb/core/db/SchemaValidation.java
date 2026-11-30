package ru.vtb.core.db;

import org.hibernate.boot.Metadata;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.model.relational.Sequence;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.dialect.Dialect;
import org.hibernate.engine.config.spi.ConfigurationService;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Table;
import org.hibernate.tool.schema.extract.spi.ColumnInformation;
import org.hibernate.tool.schema.extract.spi.SequenceInformation;
import org.hibernate.tool.schema.extract.spi.TableInformation;
import org.hibernate.tool.schema.internal.DefaultSchemaFilter;
import org.hibernate.tool.schema.internal.ExceptionHandlerHaltImpl;
import org.hibernate.tool.schema.internal.GroupedSchemaValidatorImpl;
import org.hibernate.tool.schema.internal.HibernateSchemaManagementTool;
import org.hibernate.tool.schema.spi.ContributableMatcher;
import org.hibernate.tool.schema.spi.ExecutionOptions;
import org.hibernate.tool.schema.spi.SchemaManagementException;
import org.hibernate.tool.schema.spi.SchemaManagementTool;
import org.hibernate.tool.schema.spi.SchemaManagementToolCoordinator;

import java.util.*;

/**
 * Проверка маппинга entity против реальной схемы — те же правила, что у {@code hbm2ddl.auto=validate}
 * (нет таблицы, нет колонки, несовместимый тип, нет последовательности), только читает метаданные JDBC
 * и не останавливается на первом расхождении: возвращает все.
 * <p>
 * Опирается на валидатор Hibernate (GroupedSchemaValidatorImpl, internal API Hibernate 6.6): при обновлении
 * Hibernate проверять selftest-ом SessionFactoryContainerTest.
 */
final class SchemaValidation {

    private SchemaValidation() {
    }

    static List<String> validate(DbSessionFactory factory) {
        Metadata metadata = factory.metadata();
        StandardServiceRegistry registry = factory.registry();
        HibernateSchemaManagementTool tool = (HibernateSchemaManagementTool) registry.getService(SchemaManagementTool.class);
        Map<String, Object> settings = registry.getService(ConfigurationService.class).getSettings();
        ExecutionOptions options = SchemaManagementToolCoordinator.buildExecutionOptions(settings, ExceptionHandlerHaltImpl.INSTANCE);

        CollectingValidator validator = new CollectingValidator(tool, entitiesByTable(metadata));
        validator.doValidation(metadata, options, ContributableMatcher.ALL);
        return validator.problems.stream().map(p -> "БД '%s': %s".formatted(factory.dbName(), p)).toList();
    }

    private static Map<Table, String> entitiesByTable(Metadata metadata) {
        Map<Table, String> result = new IdentityHashMap<>();
        for (PersistentClass entity : metadata.getEntityBindings()) {
            result.merge(entity.getTable(), simpleName(entity), (a, b) -> a + ", " + b);
        }
        return result;
    }

    private static String simpleName(PersistentClass entity) {
        Class<?> type = entity.getMappedClass();
        return type == null ? entity.getEntityName() : type.getSimpleName();
    }

    private static final class CollectingValidator extends GroupedSchemaValidatorImpl {

        private final Map<Table, String> entities;
        private final List<String> problems = new ArrayList<>();

        CollectingValidator(HibernateSchemaManagementTool tool, Map<Table, String> entities) {
            super(tool, DefaultSchemaFilter.INSTANCE);
            this.entities = entities;
        }

        private String owner(Table table) {
            String entity = entities.get(table);
            return "%s (таблица %s)".formatted(entity == null ? "—" : entity, table.getQualifiedTableName());
        }

        @Override
        protected void validateTable(Table table, TableInformation tableInformation, Metadata metadata,
                                     ExecutionOptions options, Dialect dialect) {
            if (tableInformation == null) {
                problems.add("%s: таблица не найдена".formatted(owner(table)));
                return;
            }
            for (Column column : table.getColumns()) {
                ColumnInformation columnInformation = tableInformation.getColumn(Identifier.toIdentifier(column.getQuotedName()));
                if (columnInformation == null) {
                    problems.add("%s: колонка '%s' не найдена".formatted(owner(table), column.getName()));
                    continue;
                }
                try {
                    validateColumnType(table, column, columnInformation, metadata, options, dialect);
                } catch (SchemaManagementException e) {
                    problems.add("%s: колонка '%s' — несовместимый тип: %s".formatted(owner(table), column.getName(), e.getMessage()));
                }
            }
        }

        @Override
        protected void validateSequence(Sequence sequence, SequenceInformation sequenceInformation) {
            try {
                super.validateSequence(sequence, sequenceInformation);
            } catch (SchemaManagementException e) {
                problems.add("последовательность %s: %s".formatted(sequence.getName(), e.getMessage()));
            }
        }
    }
}
