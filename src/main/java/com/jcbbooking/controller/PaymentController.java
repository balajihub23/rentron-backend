package com.jcbbooking.controller;

import com.jcbbooking.model.Booking;
import com.jcbbooking.model.BookingSetting;
import com.jcbbooking.model.User;
import com.jcbbooking.repository.BookingRepository;
import com.jcbbooking.repository.UserRepository;
import com.jcbbooking.service.BookingAssignmentService;
import com.jcbbooking.util.ApiResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import com.jcbbooking.security.CustomUserDetails;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/payments")
@RequiredArgsConstructor
@Slf4j
public class PaymentController {

    private final BookingRepository bookingRepository;
    private final UserRepository userRepository;
    private final BookingAssignmentService bookingAssignmentService;
    private final com.jcbbooking.repository.DriverRepository driverRepository;
    private final com.jcbbooking.websocket.WebSocketNotificationService webSocketNotificationService;

    private final com.jcbbooking.service.RazorpayGateway gateway;

    private boolean assigned(Booking b, CustomUserDetails caller) {
        return caller != null && b.getDriverId() != null && driverRepository.findByUserId(caller.getId())
                .map(d -> b.getDriverId().equals(d.getId())).orElse(false);
    }

    private boolean canPay(Booking b, CustomUserDetails caller) {
        return caller != null && (caller.getId().equals(b.getCustomerId()) || assigned(b,caller))
                && List.of("STARTED","IN_PROGRESS","COMPLETED","ASSIGNED","ARRIVED","DRIVER_ON_THE_WAY").contains(b.getStatus());
    }

    private long amount(Booking b) {
        Double fare = b.getFinalFare() != null && b.getFinalFare() > 0 ? b.getFinalFare() : b.getTotalAmount();
        return fare == null ? 0 : Math.round(fare * 100);
    }

    private boolean configured(BookingSetting settings) {
        return settings.getKeyId() != null && !settings.getKeyId().isBlank() && settings.getKeySecret() != null
                && !settings.getKeySecret().isBlank() && !"******".equals(settings.getKeySecret());
    }

    @Transactional
    @PostMapping("/create-order")
    public ResponseEntity<ApiResponse<Map<String, Object>>> createRazorpayOrder(@RequestBody Map<String, Object> request, @AuthenticationPrincipal CustomUserDetails caller) {
        Long bookingId = Long.valueOf(request.get("bookingId").toString());
        log.info("REST request to create Razorpay payment order for booking ID {}", bookingId);

        Booking booking = bookingRepository.lockById(bookingId).orElse(null);
        if (booking == null) {
            return ResponseEntity.badRequest().body(ApiResponse.error("Booking not found"));
        }

        if (!canPay(booking,caller)) return ResponseEntity.status(403).body(ApiResponse.error("Payment unavailable"));
        if ("PAID".equals(booking.getPaymentStatus())) return ResponseEntity.status(409).body(ApiResponse.error("Already paid"));
        BookingSetting settings = bookingAssignmentService.getOrInitSettings();
        int tip = request.get("tip") instanceof Integer value ? value : 0;
        if (!List.of(0,20,30,50).contains(tip) || (tip > 0 &&
                (!caller.getId().equals(booking.getCustomerId()) || !"COMPLETED".equals(booking.getStatus()))))
            return ResponseEntity.badRequest().body(ApiResponse.error("Invalid gratuity"));
        long amountInPaise = amount(booking) + tip * 100L;
        String currency = settings.getCurrency() == null ? "INR" : settings.getCurrency();
        if (!configured(settings) || amountInPaise <= 0)
            return ResponseEntity.status(503).body(ApiResponse.error("Online checkout is unavailable"));
        if (booking.getGatewayOrderId() == null || !Long.valueOf(amountInPaise).equals(booking.getGatewayAmount())) {
            try {
                booking.setGatewayOrderId(gateway.order(settings, amountInPaise, currency, bookingId));
            } catch (RuntimeException ex) {
                return ResponseEntity.status(502).body(ApiResponse.error("Unable to create payment order"));
            }
            booking.setGatewayAmount(amountInPaise);
            booking.setCheckoutTip(tip);
            bookingRepository.save(booking);
        }
        String razorpayOrderId = booking.getGatewayOrderId();

        Map<String, Object> responseData = new HashMap<>();
        responseData.put("orderId", razorpayOrderId);
        responseData.put("amount", amountInPaise);
        responseData.put("currency", settings.getCurrency() != null ? settings.getCurrency() : "INR");
        responseData.put("keyId", settings.getKeyId());
        responseData.put("bookingNumber", booking.getBookingNumber());

        return ResponseEntity.ok(ApiResponse.success("Razorpay payment order created successfully", responseData));
    }

    @PostMapping("/verify-signature")
    @Transactional
    public ResponseEntity<ApiResponse<String>> verifyPaymentSignature(@RequestBody Map<String, String> payload, @AuthenticationPrincipal CustomUserDetails caller) {
        Long bookingId = Long.valueOf(payload.get("bookingId"));
        String razorpayOrderId = payload.get("razorpayOrderId");
        String razorpayPaymentId = payload.get("razorpayPaymentId");
        String razorpaySignature = payload.get("razorpaySignature");

        log.info("REST request to verify Razorpay payment signature for booking ID {}", bookingId);

        Booking booking = bookingRepository.lockById(bookingId).orElse(null);
        if (booking == null) {
            return ResponseEntity.badRequest().body(ApiResponse.error("Booking not found"));
        }

        if (!canPay(booking,caller)) return ResponseEntity.status(403).body(ApiResponse.error("Payment unavailable"));
        if (razorpayOrderId == null || !razorpayOrderId.equals(booking.getGatewayOrderId())
                || razorpayPaymentId == null || razorpayPaymentId.isBlank()
                || booking.getGatewayAmount() == null)
            return ResponseEntity.badRequest().body(ApiResponse.error("Payment order mismatch"));
        // Replay Protection / Idempotency check (Task 9)
        if ("PAID".equalsIgnoreCase(booking.getPaymentStatus())) {
            if (!razorpayPaymentId.equals(booking.getGatewayPaymentId())) return ResponseEntity.status(409).body(ApiResponse.error("Already settled"));
            return ResponseEntity.ok(ApiResponse.success("Payment already verified (idempotent)", razorpayPaymentId));
        }

        BookingSetting settings = bookingAssignmentService.getOrInitSettings();
        String secret = settings.getKeySecret();

        int tip = booking.getCheckoutTip() == null ? 0 : booking.getCheckoutTip();
        if (booking.getGatewayAmount() != amount(booking) + tip * 100L)
            return ResponseEntity.status(409).body(ApiResponse.error("Fare changed. Check the payment order."));
        boolean isValid = false;
        if (secret != null && !secret.isEmpty() && !"******".equals(secret) && razorpaySignature != null) {
            isValid = verifyHmacSha256(razorpayOrderId + "|" + razorpayPaymentId, secret, razorpaySignature);
        }

        if (!isValid) {
            booking.setPaymentStatus("FAILED");
            bookingRepository.save(booking);
            return ResponseEntity.badRequest().body(ApiResponse.error("Invalid Razorpay payment signature"));
        }

        try {
            if (!gateway.captured(settings, razorpayPaymentId, razorpayOrderId, booking.getGatewayAmount(),
                    settings.getCurrency() == null ? "INR" : settings.getCurrency()))
                return ResponseEntity.status(409).body(ApiResponse.error("Payment capture pending. Check payment status before retrying."));
        } catch (RuntimeException ex) {
            return ResponseEntity.status(502).body(ApiResponse.error("Payment check unavailable. Retry verification later."));
        }
        if (tip > 0) {
            booking.setDriverTip((booking.getDriverTip() == null ? 0 : booking.getDriverTip()) + tip);
            booking.setDriverAmount((booking.getDriverAmount() == null ? 0 : booking.getDriverAmount()) + tip);
            booking.setTotalAmount(booking.getTotalAmount() + tip);
            booking.setFinalFare(booking.getGatewayAmount() / 100.0);
        }
        booking.setGatewayPaymentId(razorpayPaymentId);
        booking.setPaymentStatus("PAID");
        booking.setPaymentMethod("ONLINE");
        boolean finishing = assigned(booking, caller) && List.of("STARTED","IN_PROGRESS").contains(booking.getStatus());
        if (finishing) {
            booking.setStatus("COMPLETED");
            booking.setRideCompletedAt(java.time.LocalDateTime.now());
            booking.setFinalFare(booking.getTotalAmount());
        }
        Booking saved = bookingRepository.save(booking);

        // Update driver stats if completing ride
        if (finishing && saved.getDriverId() != null) {
            driverRepository.findById(saved.getDriverId()).ifPresent(driver -> {
                driver.setTotalJobs((driver.getTotalJobs() != null ? driver.getTotalJobs() : 0) + 1);
                double prev = driver.getTotalEarnings() != null ? driver.getTotalEarnings() : 0.0;
                driver.setTotalEarnings(prev + (saved.getDriverAmount() != null ? saved.getDriverAmount() : 0.0));
                driverRepository.save(driver);
            });
        }

        webSocketNotificationService.sendBookingLifecycleEvent(bookingId, "PAYMENT_CONFIRMED", Map.of(
                "bookingId", bookingId,
                "paymentStatus", "PAID",
                "paymentMethod", "ONLINE",
                "status", saved.getStatus()
        ));

        if ("COMPLETED".equalsIgnoreCase(saved.getStatus())) {
            webSocketNotificationService.sendBookingLifecycleEvent(bookingId, "RIDE_COMPLETED", Map.of(
                    "bookingId", bookingId,
                    "status", "COMPLETED",
                    "finalFare", saved.getFinalFare() != null ? saved.getFinalFare() : saved.getTotalAmount()
            ));
        }

        return ResponseEntity.ok(ApiResponse.success("Payment verified successfully", razorpayPaymentId));
    }

    @PostMapping("/cash-received")
    @Transactional
    public ResponseEntity<ApiResponse<Booking>> confirmCashPaymentReceived(@RequestBody Map<String, Object> body, @AuthenticationPrincipal CustomUserDetails caller) {
        Long bookingId = Long.valueOf(body.get("bookingId").toString());
        log.info("REST request to confirm cash payment received for booking ID {}", bookingId);

        Booking booking = bookingRepository.lockById(bookingId).orElse(null);
        if (booking == null) {
            return ResponseEntity.badRequest().body(ApiResponse.error("Booking not found"));
        }

        if (!assigned(booking,caller)) return ResponseEntity.status(403).body(ApiResponse.error("Assigned driver required"));
        if ("PAID".equals(booking.getPaymentStatus())) return ResponseEntity.ok(ApiResponse.success("Already paid", booking));
        boolean finishing = !"COMPLETED".equals(booking.getStatus());
        if (finishing && !List.of("STARTED","IN_PROGRESS").contains(booking.getStatus()))
            return ResponseEntity.status(409).body(ApiResponse.error("Start the trip before collecting cash"));
        booking.setPaymentStatus("PAID");
        booking.setPaymentMethod("CASH");
        if (!"COMPLETED".equalsIgnoreCase(booking.getStatus())) {
            booking.setStatus("COMPLETED");
            booking.setRideCompletedAt(java.time.LocalDateTime.now());
            if (booking.getFinalFare() == null || booking.getFinalFare() <= 0.0) {
                booking.setFinalFare(booking.getTotalAmount());
            }
        }
        Booking saved = bookingRepository.save(booking);

        // Update driver stats
        if (finishing && saved.getDriverId() != null) {
            driverRepository.findById(saved.getDriverId()).ifPresent(driver -> {
                driver.setTotalJobs((driver.getTotalJobs() != null ? driver.getTotalJobs() : 0) + 1);
                double prev = driver.getTotalEarnings() != null ? driver.getTotalEarnings() : 0.0;
                driver.setTotalEarnings(prev + (saved.getDriverAmount() != null ? saved.getDriverAmount() : 0.0));
                driverRepository.save(driver);
            });
        }

        webSocketNotificationService.sendBookingLifecycleEvent(bookingId, "PAYMENT_CONFIRMED", Map.of(
                "bookingId", bookingId,
                "paymentStatus", "PAID",
                "paymentMethod", "CASH",
                "status", saved.getStatus()
        ));

        webSocketNotificationService.sendBookingLifecycleEvent(bookingId, "RIDE_COMPLETED", Map.of(
                "bookingId", bookingId,
                "status", "COMPLETED",
                "finalFare", saved.getFinalFare() != null ? saved.getFinalFare() : saved.getTotalAmount()
        ));

        return ResponseEntity.ok(ApiResponse.success("Cash payment confirmed and ride completed", saved));
    }

    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    @GetMapping("/admin/transactions")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getAdminTransactions() {
        List<Booking> bookings = bookingRepository.findAll();
        double grossRevenue = bookings.stream()
                .filter(b -> "PAID".equalsIgnoreCase(b.getPaymentStatus()) || "SETTLED".equalsIgnoreCase(b.getPaymentStatus()))
                .mapToDouble(b -> b.getTotalAmount() != null ? b.getTotalAmount() : 0.0)
                .sum();

        double pendingSettlement = bookings.stream()
                .filter(b -> "PENDING".equalsIgnoreCase(b.getPaymentStatus()) || "PROCESSING".equalsIgnoreCase(b.getPaymentStatus()))
                .mapToDouble(b -> b.getTotalAmount() != null ? b.getTotalAmount() : 0.0)
                .sum();

        List<Map<String, Object>> transactions = bookings.stream().map(b -> {
            Map<String, Object> map = new HashMap<>();
            User customer = b.getCustomerId() != null ? userRepository.findById(b.getCustomerId()).orElse(null) : null;
            String billingName = customer != null && customer.getFullName() != null ? customer.getFullName() : ("Customer #" + b.getCustomerId());
            String customerPhone = customer != null && customer.getPhone() != null ? customer.getPhone() : "";

            map.put("id", b.getId());
            map.put("transactionId", "TXN-" + (10000 + b.getId()));
            map.put("bookingId", b.getId());
            map.put("bookingNumber", b.getBookingNumber());
            map.put("billingAccount", billingName);
            map.put("customerPhone", customerPhone);
            map.put("amountCharged", b.getTotalAmount() != null ? b.getTotalAmount() : 0.0);
            map.put("gatewayRef", "pay_RAZ" + (840100 + b.getId()));
            map.put("paymentStatus", b.getPaymentStatus() != null ? b.getPaymentStatus() : "PENDING");
            map.put("bookingStatus", b.getStatus());
            map.put("createdAt", b.getCreatedAt());
            return map;
        }).toList();

        Map<String, Object> responseData = new HashMap<>();
        responseData.put("grossRevenue", grossRevenue);
        responseData.put("pendingSettlement", pendingSettlement);
        responseData.put("totalTransactions", transactions.size());
        responseData.put("transactions", transactions);

        return ResponseEntity.ok(ApiResponse.success("Admin transactions retrieved successfully", responseData));
    }

    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    @PutMapping("/admin/transactions/{bookingId}/status")
    @Transactional
    public ResponseEntity<ApiResponse<Booking>> updatePaymentStatus(
            @PathVariable Long bookingId,
            @RequestParam String status) {

        Booking booking = bookingRepository.lockById(bookingId).orElse(null);
        if (booking == null) {
            return ResponseEntity.badRequest().body(ApiResponse.error("Booking not found"));
        }

        booking.setPaymentStatus(status.toUpperCase());
        if ("PAID".equalsIgnoreCase(status) && "PENDING".equalsIgnoreCase(booking.getStatus())) {
            booking.setStatus("CONFIRMED");
        }
        Booking saved = bookingRepository.save(booking);
        return ResponseEntity.ok(ApiResponse.success("Payment status updated successfully", saved));
    }

    private boolean verifyHmacSha256(String data, String secret, String expectedSignature) {
        try {
            Mac sha256Hmac = Mac.getInstance("HmacSHA256");
            SecretKeySpec secretKey = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
            sha256Hmac.init(secretKey);
            byte[] hash = sha256Hmac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return java.security.MessageDigest.isEqual(sb.toString().getBytes(StandardCharsets.US_ASCII), expectedSignature.getBytes(StandardCharsets.US_ASCII));
        } catch (Exception e) {
            log.error("HMAC SHA256 calculation failed: {}", e.getMessage());
            return false;
        }
    }
}
