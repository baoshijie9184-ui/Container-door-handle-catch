package com.ruanzhu.doorhandle.module.ai.assistant.service.impl;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Maintain historical workflow references during an authorized session deletion. */
@Repository
public class LegacyChatActionStore {
    private final JdbcTemplate jdbc;

    public LegacyChatActionStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void deleteSession(long user, String session) {
        String current = lockSession(user, session);
        jdbc.update("DELETE FROM workflow_instance WHERE kind='LEGACY_CHAT_ACTION' AND chat_action_session_id=?", current);
    }

    private String lockSession(long user,String session) {
        if(user<=0||session==null)throw new SecurityException("会话不属于当前账号");
        var rows=jdbc.queryForList("SELECT session_id,user_id FROM chat_session WHERE session_id=? FOR UPDATE",session);
        if(rows.size()!=1||((Number)rows.get(0).get("user_id")).longValue()!=user)throw new SecurityException("会话不属于当前账号");
        return (String)rows.get(0).get("session_id");
    }
}
