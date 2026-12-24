// Spring Boot entry point of the Ditto Java minimal app. Generated into the java-sdk
// skill's examples/minimal-app.md by scripts/sync-snippets.py; CI fails on drift.
// snippet:start java-spring-application
package com.example.cars;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class CarsApplication {
    public static void main(String[] args) {
        SpringApplication.run(CarsApplication.class, args);
    }
}
// snippet:end java-spring-application
