package com.ruanzhu.doorhandle.server.config;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BusinessSeedRetirementTest {
    @Test
    void explicitLegacyOverrideCannotExecuteStartupSqlAgainstCompactDatabase() {
        var runner = new BusinessSeedDataConfig().importBusinessSeedData();
        var error = assertThrows(IllegalStateException.class, () -> runner.run());
        assertTrue(error.getMessage().contains("已退役"));
    }
}
