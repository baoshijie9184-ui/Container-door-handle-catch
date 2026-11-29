package com.ruanzhu.doorhandle.module.device.service.impl;

import com.ruanzhu.doorhandle.common.BusinessException;
import com.ruanzhu.doorhandle.contracts.organization.OrganizationDirectoryApi;
import com.ruanzhu.doorhandle.module.device.entity.Employee;
import com.ruanzhu.doorhandle.module.device.mapper.EmployeeMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class EmployeeCreationPolicyTest {
    final EmployeeMapper mapper = mock(EmployeeMapper.class);
    final OrganizationDirectoryApi organization = mock(OrganizationDirectoryApi.class);
    final EmployeeServiceImpl service = spy(new EmployeeServiceImpl());

    @BeforeEach void setup() {
        var users=mock(com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory.class);
        ReflectionTestUtils.setField(service,"users",users);
        when(users.lockAuthenticatedCreator()).thenReturn(new com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory.Creator(19L,"SUP-001",true,"SUP-001","主管"));
        ReflectionTestUtils.setField(service,"employeeMapper",mapper);
        ReflectionTestUtils.setField(service,"organization",organization);
        when(organization.requireDepartment(any(),any())).thenReturn(new OrganizationDirectoryApi.DepartmentIdentity(1L,"Existing department"));
        doReturn(true).when(service).save(any(Employee.class));
        doReturn(true).when(service).updateById(any(Employee.class));
    }
    Employee employee(String type,String number) {
        var value=new Employee();value.setEmployeeType(type);value.setEmployeeNumber(number);value.setVersion(0);return value;
    }
    @Test void createsAllThreeStaffTypesWithCategoryBoundNumbers() {
        for(String[] type:new String[][]{{"DETECTION","DET"},{"COLLECTION","COL"},{"MAINTENANCE","MNT"}}) {
            var value=employee(type[0],"091");
            assertThat(service.add(value)).isTrue();
            assertThat(value.getEmployeeNumber()).isEqualTo(type[1]+"-091");
            verify(service).save(value);
        }
    }
    @Test void rejectsSupervisorAndForgedPrefixBeforeAnyWrite() {
        for(var value:new Employee[]{employee("SUPERVISOR","SUP-091"),employee("ADMIN","091"),employee(null,"091"),employee("DETECTION","COL-091")})
            assertThatThrownBy(()->service.add(value)).isInstanceOfSatisfying(BusinessException.class,e->assertThat(e.getCode()).isEqualTo(400));
        verify(service,never()).save(any(Employee.class));verifyNoInteractions(organization,mapper);
    }
    @Test void duplicateNumberReturnsAConflictInsteadOfAnUnknownSaveOutcome() {
        doThrow(new org.springframework.dao.DuplicateKeyException("unique employee number")).when(service).save(any(Employee.class));
        assertThatThrownBy(()->service.add(employee("DETECTION","DET-001")))
            .isInstanceOfSatisfying(BusinessException.class,e->assertThat(e.getCode()).isEqualTo(409));
    }
    @Test void ordinaryEmployeeCannotBeConvertedIntoASupervisor() {
        var original=employee("DETECTION","DET-091");original.setId(91L);when(mapper.selectById(91L)).thenReturn(original);
        var update=employee("SUPERVISOR","SUP-091");update.setId(91L);
        assertThatThrownBy(()->service.update(update)).isInstanceOfSatisfying(BusinessException.class,e->assertThat(e.getCode()).isEqualTo(400));
        verify(service,never()).updateById(any(Employee.class));verifyNoInteractions(organization);
    }
    @Test void existingSupervisorMayEditProfileButNotNumberOrPosition() {
        var original=employee("SUPERVISOR","SUP-001");original.setId(72L);when(mapper.selectById(72L)).thenReturn(original);
        var profile=employee("SUPERVISOR","SUP-001");profile.setId(72L);profile.setName("主管");
        assertThat(service.update(profile)).isTrue();
        for(var value:new Employee[]{employee("SUPERVISOR","SUP-091"),employee("DETECTION","DET-001")}) {
            value.setId(72L);assertThatThrownBy(()->service.update(value)).isInstanceOf(BusinessException.class);
        }
        verify(service,times(1)).updateById(any(Employee.class));
    }
    @Test void boundEmployeeIdentityChangesAreRejectedWithoutBreakingLoginAssociation() {
        var original=employee("DETECTION","DET-001");original.setId(1L);when(mapper.selectById(1L)).thenReturn(original);
        doThrow(new BusinessException(409,"bound")).when(organization).assertEmployeeUnbound(1L);
        for(var value:new Employee[]{employee("DETECTION","DET-091"),employee("COLLECTION","COL-001")}) {
            value.setId(1L);assertThatThrownBy(()->service.update(value)).isInstanceOfSatisfying(BusinessException.class,e->assertThat(e.getCode()).isEqualTo(409));
        }
        verify(service,never()).updateById(any(Employee.class));
    }
    @Test void unrelatedLegacyProfileEditKeepsItsRecordedNumber() {
        var original=employee("COLLECTION","EMP-073");original.setId(73L);when(mapper.selectById(73L)).thenReturn(original);
        var profile=employee("COLLECTION","EMP-073");profile.setId(73L);profile.setName("林涛");
        assertThat(service.update(profile)).isTrue();assertThat(profile.getEmployeeNumber()).isEqualTo("EMP-073");
        verify(organization,never()).assertEmployeeUnbound(any());
    }
}
