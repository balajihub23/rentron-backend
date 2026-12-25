package com.jcbbooking.controller;

import com.jcbbooking.model.Booking;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class DriverBalanceTest {
    @Test
    void cashIsEarnedButAlreadyCollected() {
        var trips = List.of(Booking.builder().paymentMethod("CASH").driverAmount(150.0).build(),
                Booking.builder().paymentMethod("ONLINE").driverAmount(200.0).build());
        assertEquals(350.0, DriverEarningsController.earned(trips, false));
        assertEquals(200.0, DriverEarningsController.earned(trips, true));
    }
}
