// The document shape the minimal app stores. Generated into the java-sdk skill's
// examples/minimal-app.md by scripts/sync-snippets.py; CI fails on drift.
// snippet:start java-spring-car
package com.example.cars;

import com.ditto.java.DittoException;
import com.ditto.java.serialization.DittoCborSerializable;

public record Car(String id, String make, long mileage) {

    DittoCborSerializable.Dictionary toDocument() {
        return DittoCborSerializable.buildDictionary()
            .put("_id", id)
            .put("make", make)
            .put("mileage", mileage)
            .build();
    }

    // Copy fields out while the query result is still open.
    static Car fromDocument(DittoCborSerializable.Dictionary value) throws DittoException {
        return new Car(
            value.get("_id").asString(),
            value.get("make").asString(),
            value.get("mileage").asLong()
        );
    }
}
// snippet:end java-spring-car
