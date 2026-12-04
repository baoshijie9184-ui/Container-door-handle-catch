package com.ruanzhu.doorhandle.module.report.event;

@FunctionalInterface
public interface ReportEventTransport {
    void send(String reportId,String payload)throws Exception;
}
