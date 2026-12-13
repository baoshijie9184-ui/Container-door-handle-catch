package com.ruanzhu.doorhandle.contracts.detection;

public interface EventBroker {
    boolean isEnabled();
    String getBootstrapServers();
}
