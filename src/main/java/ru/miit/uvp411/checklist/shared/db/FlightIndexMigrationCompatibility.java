package ru.miit.uvp411.checklist.shared.db;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationState;
import org.flywaydb.core.api.MigrationVersion;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Bridges databases created before V202611111200 was renamed to V202611271200.
 * The migration SQL is unchanged; old databases already have its index, so remove
 * that index immediately before Flyway replays the renamed migration.
 */
@Configuration(proxyBeanMethods = false)
class FlightIndexMigrationCompatibility {

    private static final MigrationVersion LEGACY_VERSION = MigrationVersion.fromVersion("202611111200");
    private static final MigrationVersion CURRENT_VERSION = MigrationVersion.fromVersion("202611271200");

    @Bean
    FlywayMigrationStrategy flywayMigrationStrategy(DataSource dataSource) {
        return flyway -> {
            MigrationInfo[] applied = flyway.info().applied();
            List<MigrationInfo> missing = Arrays.stream(applied)
                    .filter(info -> info.getState() == MigrationState.MISSING_SUCCESS
                            || info.getState() == MigrationState.MISSING_FAILED)
                    .toList();

            if (missing.stream().anyMatch(info -> !LEGACY_VERSION.equals(info.getVersion()))) {
                throw new IllegalStateException("Flyway обнаружил отсутствующую миграцию, не связанную с переименованием индекса рейсов");
            }

            MigrationInfo legacy = missing.stream()
                    .filter(info -> LEGACY_VERSION.equals(info.getVersion()))
                    .findFirst().orElse(null);
            if (legacy != null) {
                if (legacy.getState() != MigrationState.MISSING_SUCCESS) {
                    throw new IllegalStateException("Старая миграция индекса рейсов завершилась ошибкой; требуется ручная проверка БД");
                }

                MigrationInfo renamed = Arrays.stream(flyway.info().all())
                        .filter(info -> CURRENT_VERSION.equals(info.getVersion()))
                        .findFirst()
                        .orElseThrow(() -> new IllegalStateException("Не найдена переименованная миграция индекса рейсов"));
                if (!Objects.equals(legacy.getChecksum(), renamed.getResolvedChecksum())) {
                    throw new IllegalStateException("Содержимое переименованной миграции индекса рейсов отличается от исходной версии");
                }

                if (!renamed.isApplied()) {
                    dropExistingFlightIndex(dataSource);
                }
            }

            flyway.migrate();
        };
    }

    private static void dropExistingFlightIndex(DataSource dataSource) {
        try (Connection connection = dataSource.getConnection();
             var statement = connection.createStatement()) {
            statement.execute("drop index if exists ops.flight_date_std_idx");
        } catch (SQLException e) {
            throw new IllegalStateException("Не удалось подготовить повторное применение миграции индекса рейсов", e);
        }
    }
}
