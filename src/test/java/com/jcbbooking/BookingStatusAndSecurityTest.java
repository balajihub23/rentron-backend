package com.jcbbooking;

import com.jcbbooking.controller.BookingController;
import com.jcbbooking.controller.PaymentController;
import com.jcbbooking.model.*;
import com.jcbbooking.repository.*;
import com.jcbbooking.security.CustomUserDetails;
import com.jcbbooking.service.BookingAssignmentService;
import com.jcbbooking.util.ApiResponse;
import com.jcbbooking.websocket.WebSocketNotificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class BookingStatusAndSecurityTest {

    @Mock
    private BookingRepository bookingRepository;

    @Mock
    private BookingAssignmentService bookingAssignmentService;

    @Mock
    private DriverRepository driverRepository;

    @Mock
    private ContractorRepository contractorRepository;

    @Mock
    private BookingEventHistoryRepository bookingEventHistoryRepository;

    @Mock
    private BookingAssignmentRepository bookingAssignmentRepository;

    @Mock
    private WebSocketNotificationService webSocketNotificationService;

    @Mock
    private UserRepository userRepository;

    @InjectMocks
    private BookingController bookingController;

    @InjectMocks
    private PaymentController paymentController;

    private User customerUser1;
    private User customerUser2;
    private User driverUser1;
    private CustomUserDetails customerDetails1;
    private CustomUserDetails customerDetails2;
    private CustomUserDetails driverDetails1;
    private Booking sampleBooking;
    private Driver sampleDriver1;

    @BeforeEach
    void setUp() {
        customerUser1 = User.builder().id(101L).phone("9876543210").role(Role.CUSTOMER).build();
        customerUser2 = User.builder().id(102L).phone("9876543211").role(Role.CUSTOMER).build();
        driverUser1 = User.builder().id(201L).phone("9876543212").role(Role.DRIVER).build();

        customerDetails1 = new CustomUserDetails(customerUser1);
        customerDetails2 = new CustomUserDetails(customerUser2);
        driverDetails1 = new CustomUserDetails(driverUser1);

        sampleDriver1 = Driver.builder()
                .id(11L)
                .userId(201L)
                .fullName("Ravi Kumar")
                .phone("9876543212")
                .build();

        sampleBooking = Booking.builder()
                .id(1L)
                .bookingNumber("BK-TEST-1")
                .customerId(101L)
                .driverId(11L)
                .status("CONFIRMED")
                .paymentStatus("PENDING")
                .totalAmount(500.0)
                .otp("4521")
                .otpGeneratedAt(LocalDateTime.now())
                .otpExpiresAt(LocalDateTime.now().plusHours(24))
                .otpAttempts(0)
                .otpMaxAttempts(5)
                .build();
    }

    @Test
    @DisplayName("18. Invalid status transition returns HTTP 409 Conflict")
    void testInvalidStatusTransitionReturnsConflict() {
        // PENDING cannot transition directly to STARTED
        sampleBooking.setStatus("PENDING");
        when(bookingRepository.findById(1L)).thenReturn(Optional.of(sampleBooking));

        ResponseEntity<ApiResponse<Booking>> response = bookingController.updateBookingStatus(
                1L, "STARTED", "Invalid skip", customerDetails1
        );

        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        assertFalse(response.getBody().isSuccess());
        assertTrue(response.getBody().getMessage().contains("Invalid state transition"));
    }

    @Test
    @DisplayName("19. Unauthorized booking access returns HTTP 403 Forbidden")
    void testUnauthorizedBookingAccessReturnsForbidden() {
        // Booking belongs to customer 101L, but accessed by customer 102L
        when(bookingRepository.findById(1L)).thenReturn(Optional.of(sampleBooking));

        ResponseEntity<ApiResponse<Booking>> response = bookingController.getBookingById(1L, customerDetails2);

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        assertFalse(response.getBody().isSuccess());
        assertTrue(response.getBody().getMessage().contains("Unauthorized access"));
    }

    @Test
    @DisplayName("20. Duplicate payment verification returns idempotent success without duplicate dispatch")
    void testDuplicatePaymentReplayProtection() {
        sampleBooking.setPaymentStatus("PAID");
        sampleBooking.setStatus("STARTED");
        sampleBooking.setGatewayOrderId("order_123");
        sampleBooking.setGatewayAmount(50000L);
        sampleBooking.setGatewayPaymentId("pay_456");
        when(bookingRepository.lockById(1L)).thenReturn(Optional.of(sampleBooking));

        Map<String, String> payload = Map.of(
                "bookingId", "1",
                "razorpayOrderId", "order_123",
                "razorpayPaymentId", "pay_456",
                "razorpaySignature", "sig_789"
        );

        ResponseEntity<ApiResponse<String>> response = paymentController.verifyPaymentSignature(payload, customerDetails1);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertTrue(response.getBody().isSuccess());
        assertTrue(response.getBody().getMessage().contains("idempotent"));

        // Auto assignment should NOT be re-triggered
        verify(bookingAssignmentService, never()).startAutoAssignmentProcess(any());
    }

    @Test
    @DisplayName("21. Invalid payment signature marks payment as FAILED")
    void testInvalidPaymentSignatureMarksFailed() {
        BookingSetting setting = BookingSetting.builder()
                .keySecret("actual_secret_key_12345")
                .build();
        when(bookingAssignmentService.getOrInitSettings()).thenReturn(setting);
        sampleBooking.setStatus("STARTED");
        sampleBooking.setGatewayOrderId("order_123");
        sampleBooking.setGatewayAmount(50000L);
        sampleBooking.setGatewayPaymentId("pay_456");
        when(bookingRepository.lockById(1L)).thenReturn(Optional.of(sampleBooking));

        Map<String, String> payload = Map.of(
                "bookingId", "1",
                "razorpayOrderId", "order_123",
                "razorpayPaymentId", "pay_456",
                "razorpaySignature", "invalid_bogus_signature"
        );

        ResponseEntity<ApiResponse<String>> response = paymentController.verifyPaymentSignature(payload, customerDetails1);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertFalse(response.getBody().isSuccess());
        assertEquals("FAILED", sampleBooking.getPaymentStatus());
        verify(bookingRepository).save(sampleBooking);
    }

    @Test
    @DisplayName("22. Ride start OTP verification succeeds, sets otpVerifiedAt and nullifies plaintext OTP")
    void testRideStartOtpVerificationSuccess() {
        when(bookingRepository.findById(1L)).thenReturn(Optional.of(sampleBooking));
        when(driverRepository.findByUserId(201L)).thenReturn(Optional.of(sampleDriver1));
        when(bookingRepository.save(any(Booking.class))).thenAnswer(inv -> inv.getArgument(0));

        ResponseEntity<ApiResponse<Booking>> response = bookingController.verifyOtpAndStart(1L, "4521", driverDetails1);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertTrue(response.getBody().isSuccess());
        Booking saved = response.getBody().getData();
        assertEquals("STARTED", saved.getStatus());
        assertNotNull(saved.getOtpVerifiedAt());
        assertNull(saved.getOtp(), "Plaintext OTP must be nullified for one-time use");
    }

    @Test
    @DisplayName("23. Expired ride start OTP returns HTTP 400 Bad Request")
    void testExpiredRideStartOtpReturnsBadRequest() {
        sampleBooking.setOtpExpiresAt(LocalDateTime.now().minusHours(1)); // expired
        when(bookingRepository.findById(1L)).thenReturn(Optional.of(sampleBooking));
        when(driverRepository.findByUserId(201L)).thenReturn(Optional.of(sampleDriver1));

        ResponseEntity<ApiResponse<Booking>> response = bookingController.verifyOtpAndStart(1L, "4521", driverDetails1);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertFalse(response.getBody().isSuccess());
        assertTrue(response.getBody().getMessage().contains("OTP_EXPIRED"));
    }

    @Test
    @DisplayName("24. Replay of already verified OTP returns HTTP 400 Bad Request")
    void testReplayOfAlreadyVerifiedOtpReturnsBadRequest() {
        sampleBooking.setOtpVerifiedAt(LocalDateTime.now().minusMinutes(10)); // already verified
        when(bookingRepository.findById(1L)).thenReturn(Optional.of(sampleBooking));
        when(driverRepository.findByUserId(201L)).thenReturn(Optional.of(sampleDriver1));

        ResponseEntity<ApiResponse<Booking>> response = bookingController.verifyOtpAndStart(1L, "4521", driverDetails1);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertFalse(response.getBody().isSuccess());
        assertTrue(response.getBody().getMessage().contains("OTP_ALREADY_USED"));
    }

    @Test
    @DisplayName("25. OTP verification locked out after maximum retry limit exceeded")
    void testOtpVerificationLockedOutAfterMaxAttempts() {
        sampleBooking.setOtpAttempts(5); // 5 failed attempts
        when(bookingRepository.findById(1L)).thenReturn(Optional.of(sampleBooking));
        when(driverRepository.findByUserId(201L)).thenReturn(Optional.of(sampleDriver1));

        ResponseEntity<ApiResponse<Booking>> response = bookingController.verifyOtpAndStart(1L, "4521", driverDetails1);

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, response.getStatusCode());
        assertFalse(response.getBody().isSuccess());
        assertTrue(response.getBody().getMessage().contains("OTP_LOCKED"));
    }

    @Test
    @DisplayName("26. Unauthorized invoice access returns HTTP 403 Forbidden")
    void testUnauthorizedInvoiceAccessReturnsForbidden() {
        when(bookingRepository.findById(1L)).thenReturn(Optional.of(sampleBooking));

        // Booking belongs to customer 101L, customer 102L attempts access
        ResponseEntity<ApiResponse<Map<String, Object>>> response = bookingController.getInvoice(1L, customerDetails2);

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        assertFalse(response.getBody().isSuccess());
        assertTrue(response.getBody().getMessage().contains("Unauthorized access"));
    }

    @Test
    @DisplayName("27. Unauthorized live tracking access returns HTTP 403 Forbidden")
    void testUnauthorizedLiveTrackingAccessReturnsForbidden() {
        when(bookingRepository.findById(1L)).thenReturn(Optional.of(sampleBooking));

        // Customer 102 attempts to track customer 101's booking
        ResponseEntity<ApiResponse<Map<String, Object>>> response = bookingController.getLiveTracking(1L, customerDetails2);

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        assertFalse(response.getBody().isSuccess());
        assertTrue(response.getBody().getMessage().contains("Unauthorized access"));
    }

    @Test
    @DisplayName("28. Unauthorized candidate attempting to accept offer returns HTTP 403 Forbidden")
    void testUnauthorizedCandidateAcceptanceReturnsForbidden() {
        // Driver 11 belongs to user 201L. Calling as user 102L (customer)
        ResponseEntity<ApiResponse<String>> response = bookingController.acceptBookingOffer(1L, "DRIVER", 11L, customerDetails2);

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        assertFalse(response.getBody().isSuccess());
    }

    @Test
    void onlyCustomerReceivesPickupCode() throws Exception {
        var mapper = new tools.jackson.databind.ObjectMapper();
        var context = org.springframework.security.core.context.SecurityContextHolder.getContext();
        try {
            for (var caller : java.util.List.of(customerDetails1, customerDetails2, driverDetails1)) {
                context.setAuthentication(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                        caller, null, caller.getAuthorities()));
                var json = mapper.readTree(mapper.writeValueAsString(sampleBooking));
                org.junit.jupiter.api.Assertions.assertEquals(caller == customerDetails1, "4521".equals(json.path("otp").asText()));
            }
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    void cashConfirmationRetryCreditsOnce() {
        sampleBooking.setStatus("IN_PROGRESS");
        when(bookingRepository.lockById(1L)).thenReturn(Optional.of(sampleBooking));
        when(driverRepository.findByUserId(201L)).thenReturn(Optional.of(sampleDriver1));
        when(driverRepository.findById(11L)).thenReturn(Optional.of(sampleDriver1));
        when(bookingRepository.save(sampleBooking)).thenReturn(sampleBooking);
        for (int i = 0; i < 2; i++) {
            var response = paymentController.confirmCashPaymentReceived(Map.of("bookingId", 1L), driverDetails1);
            org.junit.jupiter.api.Assertions.assertEquals(200, response.getStatusCode().value());
        }
        verify(driverRepository, times(1)).save(sampleDriver1);
        org.junit.jupiter.api.Assertions.assertEquals("COMPLETED", sampleBooking.getStatus());
    }

    @Mock private com.jcbbooking.service.PricingService pricingService;

    @Test
    void lateCancellationQuotesConfiguredFeeAndRequiresConsent() {
        sampleBooking.setStatus("ARRIVED");
        when(bookingRepository.findById(1L)).thenReturn(Optional.of(sampleBooking));
        when(bookingRepository.lockById(1L)).thenReturn(Optional.of(sampleBooking));
        Pricing price = new Pricing();
        price.setCancellationFee(50.0);
        when(pricingService.getPricingByProductId(sampleBooking.getProductId())).thenReturn(price);
        assertEquals(50.0, bookingController.quoteCancellation(1L, customerDetails1).getBody().getData());
        assertEquals(409, bookingController.cancelBooking(1L, 0.0, "Plans changed", customerDetails1).getStatusCode().value());
        assertEquals("ARRIVED", sampleBooking.getStatus());
    }

    @Test
    void reviewPreservesBookingNotesAndCannotBeRepeated() {
        sampleBooking.setStatus("COMPLETED");
        sampleBooking.setNotes("Gate 2");
        when(bookingRepository.lockById(1L)).thenReturn(Optional.of(sampleBooking));
        when(driverRepository.lockById(11L)).thenReturn(Optional.of(sampleDriver1));
        Map<String,Object> review = Map.of("score", 4, "comment", "Good");
        assertEquals(200, bookingController.rateDriver(1L, review, customerDetails1).getStatusCode().value());
        assertEquals(409, bookingController.rateDriver(1L, review, customerDetails1).getStatusCode().value());
        assertEquals("Gate 2", sampleBooking.getNotes());
        assertEquals("Good", sampleBooking.getCustomerReview());
        verify(driverRepository, times(1)).save(sampleDriver1);
    }

    @Mock private com.jcbbooking.repository.AddressRepository addresses;

    @Test
    void normalizedAddressCannotBeCreatedTwiceButCanBeEdited() {
        var controller = new com.jcbbooking.controller.CustomerController(null, userRepository, addresses);
        when(userRepository.lockAddressOwner(101L)).thenReturn(Optional.of(customerUser1));
        Address first = Address.builder().id(7L).userId(101L).addressLine1("Main Road").build();
        when(addresses.findAllByUserIdAndActiveTrue(101L)).thenReturn(java.util.List.of(first));
        Address request = Address.builder().addressLine1("  MAIN   Road ").build();
        assertEquals(409, controller.saveCustomerAddress(request, customerDetails1).getStatusCode().value());
        verify(addresses, never()).save(any());
        request.setId(7L);
        when(addresses.save(any())).thenAnswer(i -> i.getArgument(0));
        assertEquals(7L, controller.saveCustomerAddress(request, customerDetails1).getBody().getData().getId());
    }

    @Test
    void locationIsSharedOnlyDuringTrip() {
        when(bookingRepository.findById(1L)).thenReturn(Optional.of(sampleBooking));
        when(driverRepository.findById(11L)).thenReturn(Optional.of(sampleDriver1));
        sampleDriver1.setLatitude(13.0);
        sampleBooking.setStatus("STARTED");
        var active = bookingController.getLiveTracking(1L, customerDetails1).getBody().getData();
        assertEquals(13.0, active.get("driverLatitude"));
        sampleBooking.setStatus("COMPLETED");
        var finished = bookingController.getLiveTracking(1L, customerDetails1).getBody().getData();
        assertFalse(finished.containsKey("driverLatitude"));
        assertFalse(finished.containsKey("driverPhone"));
    }
}
