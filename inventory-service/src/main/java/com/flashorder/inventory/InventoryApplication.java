package com.flashorder.inventory;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.util.Map;

@SpringBootApplication
@EnableScheduling
public class InventoryApplication {
    public static void main(String[] args) {
        SpringApplication application = new SpringApplication(InventoryApplication.class);
        application.setDefaultProperties(Map.of("spring.config.name", "inventory"));
        application.run(args);
    }
}
