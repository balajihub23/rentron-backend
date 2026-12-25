package com.jcbbooking.controller;

import com.jcbbooking.exception.GlobalExceptionHandler;
import com.jcbbooking.model.Booking;
import com.jcbbooking.repository.BookingRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BookingNumberTest {
    @Mock BookingRepository repository;
    @InjectMocks BookingController controller;

    @Test void newReferencesUseDatabaseIdentitiesEvenWithGapsAndConcurrentSubmissions() {
        AtomicLong ids = new AtomicLong(30);
        Set<String> inserted = ConcurrentHashMap.newKeySet();
        Set<String> references = ConcurrentHashMap.newKeySet();
        references.add("RENTRON-31");
        when(repository.saveAndFlush(any(Booking.class))).thenAnswer(call -> {
            Booking row = call.getArgument(0);
            assertNull(row.getId());
            assertTrue(inserted.add(row.getBookingNumber()));
            row.setId(ids.incrementAndGet());
            return row;
        });
        IntStream.range(0, 50).parallel().forEach(i -> {
            Booking request = Booking.builder().id(7L).bookingNumber("RENTRON-31")
                    .bookingType(i % 2 == 0 ? "HEAVY_EQUIPMENT" : "LOCAL_RIDE").build();
            Booking result = controller.insertBooking(request);
            assertEquals("RENTRON-B" + result.getId(), result.getBookingNumber());
            assertTrue(references.add(result.getBookingNumber()));
        });
        assertTrue(references.contains("RENTRON-B31"));
        verify(repository, never()).count();
        verify(repository, times(50)).flush();
    }

    @Test void sqlDetailsStayOutOfCustomerResponses() {
        var handler = new GlobalExceptionHandler();
        var failure = new DataIntegrityViolationException("Duplicate entry RENTRON-31 SQL insert into bookings");
        var response = handler.handleDataConflict(failure);
        assertEquals(409, response.getStatusCode().value());
        assertFalse(response.getBody().getMessage().contains("SQL"));
        assertFalse(handler.handleGeneralException(new RuntimeException(failure)).getBody().getMessage().contains("SQL"));
    }
}
