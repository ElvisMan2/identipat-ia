package com.mnk.identipatia;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration;

@SpringBootApplication(exclude = FlywayAutoConfiguration.class)
public class IdentipatIaApplication {

    public static void main(String[] args) {
        SpringApplication.run(IdentipatIaApplication.class, args);
    }

}
