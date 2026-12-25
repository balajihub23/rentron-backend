package com.jcbbooking.service;

import com.jcbbooking.model.BookingSetting;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DispatchRadiusTest {
    @Test void defaultAndConfiguredLayers() {
        var s = BookingSetting.builder().build();
        assertEquals(10, BookingAssignmentService.nextRadius(5,s));
        assertEquals(20, BookingAssignmentService.nextRadius(10,s));
        s.setInitialRadiusKm(3.0);
        s.setRadiusIncrementKm(4.0);
        s.setMaxRadiusKm(12.0);
        assertEquals(7, BookingAssignmentService.nextRadius(3,s));
        assertEquals(12, BookingAssignmentService.nextRadius(7,s));
    }
}
