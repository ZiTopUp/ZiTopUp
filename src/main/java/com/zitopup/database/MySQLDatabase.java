package com.zitopup.database;

import com.zitopup.ZiTopup;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import org.bukkit.configuration.file.FileConfiguration;

/**
 * MySQL / MariaDB database backend.
 * Uses HikariCP for connection pooling.
 */
public class MySQLDatabase extends AbstractSqlDatabase {

    public MySQLDatabase(ZiTopup plugin) {
        super(plugin);
    }

    @Override
    protected HikariDataSource createDataSource() {
        FileConfiguration cfg = plugin.getConfig();
        String prefix = "database.mysql.";

        String host     = cfg.getString(prefix + "host",     "localhost");
        int    port     = cfg.getInt(   prefix + "port",     3306);
        String database = cfg.getString(prefix + "database", "zitopup");
        String user     = cfg.getString(prefix + "username", "root");
        String password = cfg.getString(prefix + "password", "");
        boolean ssl     = cfg.getBoolean(prefix + "ssl",     false);
        int poolSize    = cfg.getInt(prefix + "max-pool-size", 10);
        long connTimeout= cfg.getLong(prefix + "connection-timeout", 30_000);

        String url = "jdbc:mysql://" + host + ":" + port + "/" + database
                   + "?useSSL=" + ssl
                   + "&characterEncoding=UTF-8"
                   + "&serverTimezone=UTC"
                   + "&allowPublicKeyRetrieval=true";

        HikariConfig hCfg = new HikariConfig();
        hCfg.setJdbcUrl(url);
        hCfg.setUsername(user);
        hCfg.setPassword(password);
        hCfg.setMaximumPoolSize(poolSize);
        hCfg.setMinimumIdle(2);
        hCfg.setConnectionTimeout(connTimeout);
        hCfg.setPoolName("ZiTopup-MySQL");

        // Recommended MySQL optimizations
        hCfg.addDataSourceProperty("cachePrepStmts",          "true");
        hCfg.addDataSourceProperty("prepStmtCacheSize",       "250");
        hCfg.addDataSourceProperty("prepStmtCacheSqlLimit",   "2048");
        hCfg.addDataSourceProperty("useServerPrepStmts",      "true");

        plugin.getLogger().info("[ZiTopup] Connecting to MySQL at " + host + ":" + port + "/" + database);
        return new HikariDataSource(hCfg);
    }
}
