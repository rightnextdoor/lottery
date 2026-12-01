package com.lotteryapp.config;

import org.hibernate.dialect.DatabaseVersion;
import org.hibernate.dialect.MariaDBDialect;

public class VersionAwareMariaDbDialect extends MariaDBDialect {
    public VersionAwareMariaDbDialect(DatabaseVersion _version) {
        super(_version);
    }

    @Override
    public boolean supportsIfExistsAfterAlterTable() {
        return getVersion().isSameOrAfter(10, 5, 2);
    }
}
