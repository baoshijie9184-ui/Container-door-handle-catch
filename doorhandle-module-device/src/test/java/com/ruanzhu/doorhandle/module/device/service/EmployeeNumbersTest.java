package com.ruanzhu.doorhandle.module.device.service;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EmployeeNumbersTest {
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
