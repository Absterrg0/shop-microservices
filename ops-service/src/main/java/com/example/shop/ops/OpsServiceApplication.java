package com.example.shop.ops;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

// Scans com.example.shop so the shared security and error handling in the common module load.
@SpringBootApplication(scanBasePackages = "com.example.shop")
@ConfigurationPropertiesScan
public class OpsServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(OpsServiceApplication.class, args);
    }
}
