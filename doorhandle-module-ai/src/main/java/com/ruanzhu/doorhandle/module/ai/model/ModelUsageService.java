package com.ruanzhu.doorhandle.module.ai.model;

import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import java.time.LocalDate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnProperty(prefix = "app.model-budget", name = "enabled", havingValue = "true")
public class ModelUsageService {
    private final JdbcTemplate jdbc;
    private final BusinessUserDirectory users;

    public ModelUsageService(JdbcTemplate jdbc, BusinessUserDirectory users) {
        this.jdbc = jdbc;
        this.users = users;
    }

    @Transactional(readOnly = true)
    public ModelUsageTotals analytics(String scope, int days) {
        var login = users.authenticated();
        var actor = users.current(login.userId(), login.username());
        if ((!"mine".equals(scope) && !"team".equals(scope)) || (days != 7 && days != 30))
            throw new BusinessException(400, "统计范围仅支持本人或团队，时间范围仅支持近 7 天或 30 天");
        if (actor.supervisor() != "team".equals(scope))
            throw new BusinessException(403, "当前账号无权查看该范围的用量");
        return ModelUsageTotals.read(jdbc, actor.supervisor() ? null : actor.userId(), days,
                LocalDate.now(ModelUsageTotals.BEIJING));
    }
}
