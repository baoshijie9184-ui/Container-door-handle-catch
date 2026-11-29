package com.ruanzhu.doorhandle.module.device.service;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EmployeeNumbersTest {
    @Test void newStaffUsesOnlyTheThreePersonnelTypesAndThreeDigitSerials() {
        for (String[] entry : new String[][] {{"DETECTION","DET"},{"COLLECTION","COL"},{"MAINTENANCE","MNT"}}) {
            assertEquals(entry[1]+"-001",EmployeeNumbers.forNewStaff(entry[0],"001"));
            assertEquals(entry[1]+"-999",EmployeeNumbers.forNewStaff(entry[0],"  "+entry[1].toLowerCase()+"-999  "));
            for (String invalid : new String[] {"000","01","0001","1000","202602","LAB-INSPECTOR-01","EMP-001","SUP-001","１２３",""}) {
                assertThrows(com.ruanzhu.doorhandle.common.BusinessException.class,()->EmployeeNumbers.forNewStaff(entry[0],invalid));
            }
        }
        for (String role : new String[] {"SUPERVISOR","ADMIN","INSPECTOR","OTHER","",null}) {
            assertThrows(com.ruanzhu.doorhandle.common.BusinessException.class,()->EmployeeNumbers.forNewStaff(role,"001"));
        }
        assertThrows(com.ruanzhu.doorhandle.common.BusinessException.class,()->EmployeeNumbers.forNewStaff("DETECTION","COL-001"));
        assertThrows(com.ruanzhu.doorhandle.common.BusinessException.class,()->EmployeeNumbers.forNewStaff("COLLECTION","MNT-001"));
        assertThrows(com.ruanzhu.doorhandle.common.BusinessException.class,()->EmployeeNumbers.forNewStaff("MAINTENANCE","DET-001"));
    }

    @Test void shortensOnlyFourDigitSerialsWithALeadingZero() {
        assertEquals("SUP-001",EmployeeNumbers.forPosition("SUPERVISOR","SUP-0001"));
        assertEquals("DET-001",EmployeeNumbers.forPosition("DETECTION","EMP-0001"));
        assertEquals("DET-010",EmployeeNumbers.forPosition("DETECTION","DET-0010"));
        assertEquals("DET-100",EmployeeNumbers.forPosition("DETECTION","0100"));
        assertEquals("DET-999",EmployeeNumbers.forPosition("DETECTION","0999"));
        assertEquals("DET-001",EmployeeNumbers.forPosition("DETECTION","001"));
        assertEquals("DET-1000",EmployeeNumbers.forPosition("DETECTION","1000"));
        assertEquals("DET-202602",EmployeeNumbers.forPosition("DETECTION","202602"));
        assertEquals("DET-LAB-INSPECTOR-01",EmployeeNumbers.forPosition("DETECTION","LAB-INSPECTOR-01"));
    }
}
