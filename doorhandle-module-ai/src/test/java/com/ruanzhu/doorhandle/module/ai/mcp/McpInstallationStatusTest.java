package com.ruanzhu.doorhandle.module.ai.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.module.ai.config.AgentScopeProperties;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class McpInstallationStatusTest {
    @Test void workbenchReadsOnlyTheCurrentOwnersRegistration() {
        var source=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1","sa","");
        var jdbc=new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE agent_connector(owner_user_id BIGINT,server_key VARCHAR(40),status VARCHAR(20))");
        jdbc.update("INSERT INTO agent_connector VALUES(1,'fetch','INSTALLED'),(2,'other','INSTALLING')");
        var users=mock(BusinessUserDirectory.class);
        var runtime=mock(FetchMcpRuntime.class);
        var service=new LocalMcpService(jdbc,new DataSourceTransactionManager(source),new ObjectMapper(),users,new AgentScopeProperties(),runtime);
        for(long id : new long[]{1,2}){
            String name="staff-"+id;
            when(users.current(id,name)).thenReturn(new BusinessUserDirectory.Identity(id,name,false));
            assertThat(service.installationStatus(new AgentActor(id,name,AgentActor.Role.INSPECTOR)))
                    .isEqualTo(id==1?"INSTALLED":"NOT_INSTALLED");
        }
        verifyNoInteractions(runtime);
    }
}
