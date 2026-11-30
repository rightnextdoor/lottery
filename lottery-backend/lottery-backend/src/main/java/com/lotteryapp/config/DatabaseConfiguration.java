package com.lotteryapp.config;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.util.Locale;
import javax.sql.DataSource;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.MariaDBDialect;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class DatabaseConfiguration {
    @Bean
    public HibernatePropertiesCustomizer databaseDialectCustomizer(DataSource _dataSource) {
        return properties -> {
            if (properties.containsKey(AvailableSettings.DIALECT)) {
                return;
            }
            try (Connection connection = _dataSource.getConnection()) {
                DatabaseMetaData metadata = connection.getMetaData();
                String database = metadata.getDatabaseProductName() + " "
                        + metadata.getDatabaseProductVersion();
                if (database.toLowerCase(Locale.ROOT).contains("mariadb")) {
                    properties.put(AvailableSettings.DIALECT, MariaDBDialect.class.getName());
                }
            } catch (SQLException exception) {
                throw new IllegalStateException("Unable to identify the database SQL dialect", exception);
            }
        };
    }
}
