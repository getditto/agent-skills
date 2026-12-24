// REST endpoints of the minimal app. Generated into the java-sdk skill's
// examples/minimal-app.md by scripts/sync-snippets.py; CI fails on drift.
// snippet:start java-spring-car-controller
package com.example.cars;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.concurrent.CompletionStage;

@RestController
@RequestMapping("/cars")
public class CarController {
    private final CarRepository cars;

    public CarController(CarRepository cars) {
        this.cars = cars;
    }

    // Returning the CompletionStage lets Spring MVC complete the request asynchronously
    // instead of parking a servlet thread on join().
    @PostMapping
    public CompletionStage<ResponseEntity<Car>> upsert(@RequestBody Car car) {
        return cars.upsert(car).thenApply(done -> ResponseEntity.status(HttpStatus.CREATED).body(car));
    }

    @GetMapping("/{id}")
    public CompletionStage<ResponseEntity<Car>> get(@PathVariable String id) {
        return cars.findById(id).thenApply(found -> ResponseEntity.of(found));
    }

    @GetMapping
    public List<Car> observed() {
        return cars.observedCars();
    }
}
// snippet:end java-spring-car-controller
