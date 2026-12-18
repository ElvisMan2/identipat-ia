package com.mnk.identipatia;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration;
import org.springframework.boot.context.event.ApplicationPreparedEvent;
import org.springframework.context.ApplicationListener;
import com.mnk.identipatia.provisioning.RuntimeGate;

@SpringBootApplication(exclude = FlywayAutoConfiguration.class)
public class IdentipatIaApplication {

    public static void main(String[] args) {
        SpringApplication application = new SpringApplication(IdentipatIaApplication.class);
        // ConfigData, profiles, command-line arguments and context initializers are resolved here;
        // refresh (and therefore HTTP and scheduled work) has not started yet.
        application.addListeners((ApplicationListener<ApplicationPreparedEvent>) event ->
                RuntimeGate.requireReady(event.getApplicationContext().getEnvironment()));
        application.run(args);
    }

}
