package com.ruanzhu.doorhandle.module.system.config;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.ruanzhu.doorhandle.contracts.organization.OrganizationDirectoryApi.DepartmentIdentity;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Preserve database BIGINT revisions without adding JSON dependencies to domain contracts. */
@Configuration
public class OrganizationJsonConfiguration {
    abstract static class DepartmentJson {
        @JsonSerialize(using=ToStringSerializer.class) public abstract Long version();
    }
    abstract static class PersonalProfileJson {
        @JsonSerialize(using=ToStringSerializer.class) public abstract Long id();
    }
    @Bean public Jackson2ObjectMapperBuilderCustomizer organizationIdentityJson() {
        return builder -> {
            builder.mixIn(DepartmentIdentity.class,DepartmentJson.class);
            builder.mixIn(com.ruanzhu.doorhandle.contracts.organization.EmployeeDirectoryApi.PersonalProfile.class,PersonalProfileJson.class);
        };
    }
}
