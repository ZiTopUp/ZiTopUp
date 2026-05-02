package com.zitopup.database;

import com.zitopup.ZiTopup;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.io.File;

/**
 * H2 embedded file database.
 * Uses MySQL compatibility mode so the same SQL from AbstractSqlDatabase works.
 */
public class H2Database extends AbstractSqlDatabase {

    public H2Database(ZiTopup plugin) {
        super(plugin);
    }

    @Override
    protected HikariDataSource createDataSource() throws Exception {
        File dbDir = new File(plugin.getDataFolder(), "data");
        dbDir.mkdirs();
        String dbPath = new File(dbDir, "zitopup").getAbsolutePath();

        HikariConfig cfg = new HikariConfig();
        cfg.setDriverClassName("org.h2.Driver");
        // MODE=MySQL enables ON DUPLICATE KEY support
        cfg.setJdbcUrl("jdbc:h2:file:" + dbPath + ";MODE=MySQL;NON_KEYWORDS=VALUE");
        cfg.setMaximumPoolSize(5);
        cfg.setMinimumIdle(1);
        cfg.setConnectionTimeout(30_000);
        cfg.setPoolName("ZiTopup-H2");

        plugin.getLogger().info("[ZiTopup] Using H2 database at: " + dbPath);
        return new HikariDataSource(cfg);
    }
}
