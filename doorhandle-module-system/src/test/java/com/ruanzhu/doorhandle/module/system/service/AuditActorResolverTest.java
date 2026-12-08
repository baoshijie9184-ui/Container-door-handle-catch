package com.ruanzhu.doorhandle.module.system.service;

import com.ruanzhu.doorhandle.contracts.organization.EmployeeDirectoryApi;
import com.ruanzhu.doorhandle.module.system.entity.AccountEmployeeBinding;
import com.ruanzhu.doorhandle.module.system.entity.User;
import com.ruanzhu.doorhandle.module.system.mapper.AccountEmployeeBindingMapper;
import com.ruanzhu.doorhandle.module.system.mapper.UserMapper;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuditActorResolverTest {

    @Test
    void enrichAuditRowsResolvesUsernameDisplayNameAndEmployeeNumberWithoutOverwritingSnapshot() {
        UserMapper userMapper = mock(UserMapper.class);
        AccountEmployeeBindingMapper bindings = mock(AccountEmployeeBindingMapper.class);
        EmployeeDirectoryApi employees = mock(EmployeeDirectoryApi.class);

        User u19 = new User();
        u19.setId(19L);
        u19.setUsername("sup01");
        User u20 = new User();
        u20.setId(20L);
        u20.setUsername("chener");
        when(userMapper.selectList(any())).thenReturn(List.of(u19, u20));

        AccountEmployeeBinding b19 = new AccountEmployeeBinding();
        b19.setUserId(19L);
        b19.setEmployeeId(101L);
        when(bindings.selectByUserIds(anyCollection())).thenReturn(List.of(b19));

        when(employees.findAll(anyCollection())).thenReturn(List.of(
                new EmployeeDirectoryApi.EmployeeIdentity(101L, "EMP-001", "张主管", "ACTIVE", "SUPERVISOR", 1L, "质检部")
        ));

        AuditActorResolver resolver = new AuditActorResolver(userMapper, bindings, employees);
        Map<String, Object> row1 = new LinkedHashMap<>();
        row1.put("id", 1L);
        row1.put("actor_user_id", 19L);

        Map<String, Object> row2 = new LinkedHashMap<>();
        row2.put("id", 2L);
        row2.put("actor_user_id", 19L);
        row2.put("actor_display_name", "历史姓名快照");

        Map<String, Object> row3 = new LinkedHashMap<>();
        row3.put("id", 3L);
        row3.put("actor_user_id", 20L);

        resolver.enrichAuditRows(List.of(row1, row2, row3));

        assertThat(row1.get("actor_username")).isEqualTo("sup01");
        assertThat(row1.get("actor_display_name")).isEqualTo("张主管");
        assertThat(row1.get("actor_employee_number")).isEqualTo("EMP-001");

        assertThat(row2.get("actor_display_name")).isEqualTo("历史姓名快照");
        assertThat(row2.get("actor_username")).isEqualTo("sup01");
        assertThat(row2.get("actor_employee_number")).isEqualTo("EMP-001");

        assertThat(row3.get("actor_username")).isEqualTo("chener");
        assertThat(row3.get("actor_display_name")).isNull();
    }

    @Test
    void searchUserIdsMatchesByUsernameEmployeeNameEmployeeNumberOrId() {
        UserMapper userMapper = mock(UserMapper.class);
        AccountEmployeeBindingMapper bindings = mock(AccountEmployeeBindingMapper.class);
        EmployeeDirectoryApi employees = mock(EmployeeDirectoryApi.class);

        User u19 = new User();
        u19.setId(19L);
        u19.setUsername("sup01");
        User u20 = new User();
        u20.setId(20L);
        u20.setUsername("chener");
        when(userMapper.selectList(any())).thenReturn(List.of(u19, u20));

        AccountEmployeeBinding b19 = new AccountEmployeeBinding();
        b19.setUserId(19L);
        b19.setEmployeeId(101L);
        AccountEmployeeBinding b20 = new AccountEmployeeBinding();
        b20.setUserId(20L);
        b20.setEmployeeId(102L);
        when(bindings.selectByUserIds(anyCollection())).thenReturn(List.of(b19, b20));

        when(employees.findAll(anyCollection())).thenReturn(List.of(
                new EmployeeDirectoryApi.EmployeeIdentity(101L, "EMP-001", "张主管", "ACTIVE", "SUPERVISOR", 1L, "质检部"),
                new EmployeeDirectoryApi.EmployeeIdentity(102L, "EMP-002", "陈二", "ACTIVE", "DETECTION", 1L, "质检部")
        ));

        AuditActorResolver resolver = new AuditActorResolver(userMapper, bindings, employees);

        assertThat(resolver.searchUserIds("张主管")).containsExactly(19L);
        assertThat(resolver.searchUserIds("EMP-002")).containsExactly(20L);
        assertThat(resolver.searchUserIds("SUP")).containsExactly(19L);
        assertThat(resolver.searchUserIds("19")).contains(19L);
        assertThatThrownBy(() -> resolver.searchUserIds("a".repeat(65)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void handlesMissingDependenciesGracefully() {
        AuditActorResolver resolver = new AuditActorResolver(null, null, null);
        assertThat(resolver.resolve(List.of(19L))).isEmpty();
        assertThat(resolver.searchUserIds("张主管")).isEmpty();
        assertThat(resolver.searchUserIds("19")).containsExactly(19L);
    }
}
