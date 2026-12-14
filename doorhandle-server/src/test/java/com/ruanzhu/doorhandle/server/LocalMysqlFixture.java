package com.ruanzhu.doorhandle.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;

/** Explicit disposable local fixture; never reads .env or a business database. */
final class LocalMysqlFixture {
    private LocalMysqlFixture() {}

    static JsonNode configuration() {
        try {
            if (!System.getProperty("os.name").equals("Linux")) {
                throw new SecurityException("Local tests require Linux");
            }
            String configured = System.getProperty("doorhandle.local.mysql.config", "");
            if (configured.isBlank() || !Path.of(configured).isAbsolute()) {
                throw new SecurityException("An explicit absolute doorhandle.local.mysql.config is required");
            }
            Path path = Path.of(configured).toRealPath();
            Path work = Path.of("../work").toRealPath();
            if (!path.startsWith(work) || !Files.isRegularFile(path)) {
                throw new SecurityException("local fixture configuration must stay inside project work");
            }
            JsonNode config = new ObjectMapper().readTree(path.toFile());
            String attempt = config.path("attempt").asText();
            if (!config.path("scope").asText().equals("local-disposable-mysql")
                    || !attempt.matches("[a-f0-9]{32}") || !attempt.equals(System.getenv("DOORHANDLE_MYSQL_ATTEMPT"))) {
                throw new SecurityException("Fixture is not bound to the local database attempt");
            }
            Path data = Path.of(config.path("dataDirectory").asText()).toRealPath();
            if (!data.startsWith(path.getParent()) || !Files.isDirectory(data)) {
                throw new SecurityException("MySQL data directory must belong to this local attempt");
            }
            return config;
        } catch (java.io.IOException error) {
            throw new IllegalStateException("local fixture configuration is unavailable");
        }
    }

    static DataSource source() {
        var config = configuration();
        String database = config.path("database").asText();
        String account = config.path("username").asText();
        int port = config.path("port").asInt();
        String uuid = config.path("serverUuid").asText();
        String url = "jdbc:mysql://127.0.0.1:" + port + "/" + database
                + "?sslMode=DISABLED&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai";
        if (!database.matches("doorhandle_localit_[a-f0-9]{10}")
                || !account.equals("localit_" + database.substring("doorhandle_localit_".length()))
                || port <= 1024 || port > 65535 || port == 3306
                || !uuid.matches("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")
                || !url.equals(config.path("url").asText()) || config.path("password").asText().isBlank()) {
            throw new SecurityException("Only the explicit isolated local schema/account/server is allowed");
        }
        var source = new DriverManagerDataSource(url + "&connectTimeout=8000&socketTimeout=15000",
                account, config.path("password").asText());
        var actual = new JdbcTemplate(source).queryForMap("SELECT DATABASE() AS db, CURRENT_USER() AS account, "
                + "@@server_uuid AS uuid, @@port AS port, @@datadir AS data_directory");
        if (!database.equals(actual.get("db")) || !String.valueOf(actual.get("account")).startsWith(account + "@")
                || !uuid.equals(actual.get("uuid")) || ((Number) actual.get("port")).intValue() != port
                || !Path.of(config.path("dataDirectory").asText()).normalize().equals(
                        Path.of(String.valueOf(actual.get("data_directory"))).normalize())) {
            throw new SecurityException("Connected MySQL identity differs from the local fixture");
        }
        return source;
    }

    static String value(String name) {
        String value = configuration().path(name).asText();
        if (value.isBlank()) throw new SecurityException("Missing explicit local fixture setting: " + name);
        return value;
    }

    static String httpBase() {
        String base = value("backendBaseUrl");
        if (!base.matches("http://127\\.0\\.0\\.1:[0-9]{4,5}")
                || java.net.URI.create(base).getPort() <= 1024 || java.net.URI.create(base).getPort() > 65535) {
            throw new SecurityException("Backend must be the isolated HTTP fixture on this local host");
        }
        return base;
    }

    static Path directory(String name) {
        try {
            Path path = Path.of(value(name)).toRealPath();
            Path config = Path.of(System.getProperty("doorhandle.local.mysql.config")).toRealPath();
            if (!path.startsWith(config.getParent()) || !Files.isDirectory(path)) {
                throw new SecurityException("Fixture files must stay inside this local attempt");
            }
            return path;
        } catch (java.io.IOException error) {
            throw new IllegalStateException("local fixture directory is unavailable");
        }
    }
}
