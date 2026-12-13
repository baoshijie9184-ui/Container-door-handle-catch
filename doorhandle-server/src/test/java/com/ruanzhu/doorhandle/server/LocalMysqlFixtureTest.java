package com.ruanzhu.doorhandle.server;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.function.Consumer;
import static org.assertj.core.api.Assertions.*;

@EnabledIfSystemProperty(named="local.fixture.mysql", matches="true")
class LocalMysqlFixtureTest {
    @Test void explicitLocalFixtureSupportsRealWrites() {
        var jdbc = new JdbcTemplate(LocalMysqlFixture.source());
        jdbc.execute("CREATE TABLE local_connection_guard (id INT PRIMARY KEY, value_text VARCHAR(32))");
        try {
            jdbc.update("INSERT INTO local_connection_guard VALUES (1, 'local-only')");
            assertThat(jdbc.queryForObject("SELECT value_text FROM local_connection_guard WHERE id=1", String.class))
                    .isEqualTo("local-only");
        } finally { jdbc.execute("DROP TABLE local_connection_guard"); }
    }

    @Test void differentAttemptIsRejected() throws Exception {
        reject(config -> config.put("attempt", "invalid"), "local database attempt");
    }

    @Test void differentMysqlInstanceIsRejected() throws Exception {
        reject(config -> config.put("serverUuid", "00000000-0000-0000-0000-000000000000"), "identity differs");
    }

    @Test void businessDatabaseAndRootAreRejected() throws Exception {
        reject(config -> { config.put("database", "doorhandledb"); config.put("username", "root"); }, "isolated local");
    }

    @Test void missingConfigurationNeverFallsBackToDotenv() {
        String original = System.getProperty("doorhandle.local.mysql.config");
        try {
            System.clearProperty("doorhandle.local.mysql.config");
            assertThatThrownBy(LocalMysqlFixture::source).isInstanceOf(SecurityException.class)
                    .hasMessageContaining("explicit absolute");
        } finally { System.setProperty("doorhandle.local.mysql.config", original); }
    }

    private void reject(Consumer<ObjectNode> change, String message) throws Exception {
        String original = System.getProperty("doorhandle.local.mysql.config");
        Path source = Path.of(original);
        var mapper = new ObjectMapper();
        var config = (ObjectNode) mapper.readTree(source.toFile());
        change.accept(config);
        Path candidate = source.resolveSibling("rejected-" + UUID.randomUUID() + ".json");
        try {
            Files.writeString(candidate, mapper.writeValueAsString(config));
            System.setProperty("doorhandle.local.mysql.config", candidate.toString());
            assertThatThrownBy(LocalMysqlFixture::source).isInstanceOf(SecurityException.class).hasMessageContaining(message);
        } finally {
            System.setProperty("doorhandle.local.mysql.config", original);
            Files.deleteIfExists(candidate);
        }
    }
}
