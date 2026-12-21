package com.danyeoolgae;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class DanyeoolgaeApplication {
    public static void main(String[] args) {
        SpringApplication.run(DanyeoolgaeApplication.class, args);
    }
}
