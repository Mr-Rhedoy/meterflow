package com.meterflow;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.modulith.Modulithic;
import org.springframework.scheduling.annotation.EnableAsync;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableCaching
@EnableAsync
@Modulithic(systemName = "MeterFlow", sharedModules = "shared")
public class MeterFlowApplication {

    public static void main(String[] args) {
        SpringApplication.run(MeterFlowApplication.class, args);
    }
}
