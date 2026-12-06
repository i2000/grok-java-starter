package com.i2000.grok;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class GrokJavaStarterApplication {

    public static void main(String[] args) {
        SpringApplication.run(GrokJavaStarterApplication.class, args);
    }
}
