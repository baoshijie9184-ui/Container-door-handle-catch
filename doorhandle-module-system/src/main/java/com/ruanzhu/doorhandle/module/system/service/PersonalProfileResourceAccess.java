package com.ruanzhu.doorhandle.module.system.service;

import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import com.ruanzhu.doorhandle.contracts.collaboration.BusinessResourceAccess;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class PersonalProfileResourceAccess implements BusinessResourceAccess {
    private final JdbcTemplate jdbc;private final BusinessUserDirectory users;
    public PersonalProfileResourceAccess(JdbcTemplate jdbc,BusinessUserDirectory users){this.jdbc=jdbc;this.users=users;}
    @Override public boolean mayRead(AgentActor actor,String scope,String domain,String type,String id){
        if(!"EMPLOYEE_PROFILE".equals(domain)||!"EMPLOYEE_PROFILE_CHANGE".equals(type))return false;
        var current=users.current(actor.userId(),actor.username());
        var owners=jdbc.queryForList("SELECT owner_user_id FROM workflow_instance WHERE kind='EMPLOYEE_PROFILE_CHANGE' AND workflow_id=?",Long.class,id);
        return owners.size()==1&&(current.supervisor()||owners.get(0)==current.userId());
    }
}
