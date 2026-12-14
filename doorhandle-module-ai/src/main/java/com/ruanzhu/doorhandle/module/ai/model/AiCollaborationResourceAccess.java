package com.ruanzhu.doorhandle.module.ai.model;

import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import com.ruanzhu.doorhandle.contracts.collaboration.BusinessResourceAccess;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Same current account/range rules as configuration HTTP reads. */
@Component
public class AiCollaborationResourceAccess implements BusinessResourceAccess {
    private final JdbcTemplate jdbc;private final BusinessUserDirectory users;
    public AiCollaborationResourceAccess(JdbcTemplate jdbc,BusinessUserDirectory users){this.jdbc=jdbc;this.users=users;}
    public boolean mayRead(AgentActor actor,String scope,String domain,String type,String id){
        if(actor==null||!"ENTERPRISE".equals(scope)||id==null)return false;
        try{
            var current=users.current(actor.userId(),actor.username());
            if("MODEL_CONFIG".equals(domain)&&"LLM_CONFIGURATION".equals(type)&&id.matches("[1-9][0-9]{0,18}"))
                return current.supervisor()&&jdbc.queryForObject("SELECT COUNT(*) FROM llm_configuration WHERE revision=?",Long.class,Long.parseLong(id))==1;
            return false;
        }catch(SecurityException|org.springframework.security.core.AuthenticationException|org.springframework.security.access.AccessDeniedException|NumberFormatException denied){return false;}
    }
}
