// Subscription, observer and DQL access for the minimal app. Generated into the java-sdk
// skill's examples/minimal-app.md by scripts/sync-snippets.py; CI fails on drift.
// snippet:start java-spring-car-repository
package com.example.cars;

import com.ditto.java.Ditto;
import com.ditto.java.DittoException;
import com.ditto.java.DittoQueryResultItem;
import com.ditto.java.DittoStoreObserver;
import com.ditto.java.DittoSyncSubscription;
import com.ditto.java.serialization.DittoCborSerializable;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Repository;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletionStage;

@Repository
public class CarRepository {
    private static final Logger log = LoggerFactory.getLogger(CarRepository.class);

    private final Ditto ditto;
    // Both handles must be held and closed: dropping a reference does not unregister.
    private final DittoSyncSubscription subscription;
    private final DittoStoreObserver observer;
    private volatile List<Car> latest = List.of();

    public CarRepository(Ditto ditto) throws DittoException {
        this.ditto = ditto;
        // What this peer asks other peers to sync to it.
        this.subscription = ditto.getSync().registerSubscription("SELECT * FROM cars");
        // Fires on a Ditto thread whenever the local result changes. The result and its
        // items are closed when the listener returns: copy values out, never keep them.
        this.observer = ditto.getStore().registerObserver(
            "SELECT * FROM cars ORDER BY _id",
            result -> {
                List<Car> cars = new ArrayList<>();
                for (DittoQueryResultItem item : result.getItems()) {
                    try {
                        cars.add(Car.fromDocument(item.getValue()));
                    } catch (DittoException e) {
                        log.warn("skipping malformed car document {}", item.getJsonString(), e);
                    }
                }
                latest = List.copyOf(cars);
                log.info("observer: {} car(s)", cars.size());
            });
    }

    /** The most recent observer snapshot; never blocks. */
    public List<Car> observedCars() {
        return latest;
    }

    public CompletionStage<Void> upsert(Car car) {
        return ditto.getStore().execute(
            "INSERT INTO cars DOCUMENTS (:car) ON ID CONFLICT DO UPDATE",
            DittoCborSerializable.buildDictionary().put("car", car.toDocument()).build());
    }

    public CompletionStage<Optional<Car>> findById(String id) {
        // The handler overload closes the result after the handler returns.
        return ditto.getStore().execute(
            "SELECT * FROM cars WHERE _id = :id",
            DittoCborSerializable.buildDictionary().put("id", id).build(),
            result -> result.getItems().isEmpty()
                ? Optional.<Car>empty()
                : Optional.of(Car.fromDocument(result.getItems().get(0).getValue())));
    }

    @PreDestroy
    void close() throws DittoException, IOException {
        observer.close();
        subscription.close();
    }
}
// snippet:end java-spring-car-repository
