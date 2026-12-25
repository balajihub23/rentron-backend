package com.jcbbooking.service.impl;

import com.jcbbooking.exception.OtpException;
import com.jcbbooking.model.OtpPurpose;
import com.jcbbooking.model.OtpVerification;
import com.jcbbooking.repository.OtpVerificationRepository;
import com.jcbbooking.service.OtpCryptoService;
import com.jcbbooking.service.OtpService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.Random;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
@Slf4j
public class OtpServiceImpl implements OtpService {

    private final OtpVerificationRepository otpVerificationRepository;
    private final OtpCryptoService otpCryptoService;
    private final com.jcbbooking.service.SmsService smsService;
    private final com.jcbbooking.websocket.WebSocketNotificationService webSocketNotificationService;
    private final Random random = new Random();

    @Override
    @Transactional
    public OtpVerification generateOtp(String phone, OtpPurpose purpose) {
        log.info("Generating OTP for purpose: {}", purpose);

        // Check if there is a previous OTP record that is currently blocking the user
        Optional<OtpVerification> latestOpt = otpVerificationRepository.findFirstByPhoneAndPurposeOrderByCreatedAtDesc(phone, purpose);
        if (latestOpt.isPresent()) {
            OtpVerification lastOtp = latestOpt.get();
            if (lastOtp.getBlockedUntil() != null && lastOtp.getBlockedUntil().isAfter(LocalDateTime.now())) {
                log.warn("OTP requests blocked until {}", lastOtp.getBlockedUntil());
                throw new OtpException("OTP service is temporarily blocked for this phone due to too many failed attempts. Try again after " + lastOtp.getBlockedUntil());
            }
        }

        // Generate 6-digit random code
        String rawOtpCode = String.format("%06d", random.nextInt(900000) + 100000);
        String encryptedOtpCode = otpCryptoService.encrypt(rawOtpCode);

        OtpVerification otpVerification = OtpVerification.builder()
                .phone(phone)
                .otpCode(encryptedOtpCode)
                .purpose(purpose)
                .expiresAt(LocalDateTime.now().plusMinutes(5)) // Rule 5: 5 minutes expiry
                .verified(false)
                .attempts(0)
                .build();

        OtpVerification savedOtp = otpVerificationRepository.save(otpVerification);
        savedOtp.setRawCode(rawOtpCode);
        
        // Dispatch real SMS via Fast2SMS gateway if enabled
        try {
            boolean sent = smsService.sendOtpSms(phone, rawOtpCode);
            savedOtp.setSmsAccepted(sent);
            if (sent) {
                log.info("Fast2SMS accepted OTP request");
            } else {
                log.warn("OTP SMS delivery unavailable");
            }
        } catch (Exception ex) {
            log.warn("SMS delivery failed");
        }

        return savedOtp;
    }

    @Override
    @Transactional
    public boolean verifyOtp(String phone, String otpCode, OtpPurpose purpose) {
        log.info("Verifying OTP for purpose: {}", purpose);

        OtpVerification otpVerification = otpVerificationRepository
                .findFirstByPhoneAndPurposeOrderByCreatedAtDesc(phone, purpose)
                .orElseThrow(() -> new OtpException("No OTP has been requested for this phone number and purpose"));

        LocalDateTime now = LocalDateTime.now();

        // Rule 7: Check if temporarily blocked
        if (otpVerification.getBlockedUntil() != null && otpVerification.getBlockedUntil().isAfter(now)) {
            throw new OtpException("Too many invalid attempts. Your OTP verification is blocked until " + otpVerification.getBlockedUntil());
        }

        if (otpVerification.getVerified()) {
            throw new OtpException("This OTP has already been verified and cannot be reused");
        }

        if (otpVerification.getExpiresAt().isBefore(now)) {
            throw new OtpException("This OTP has expired. Please request a new one");
        }

        // Rule 6: Check attempts
        if (otpVerification.getAttempts() >= 5) {
            throw new OtpException("OTP verification is blocked due to excessive failures. Please request a new OTP.");
        }

        // Compare using crypto service
        boolean isMatch = otpCryptoService.matches(otpCode, otpVerification.getOtpCode());

        if (isMatch) {
            otpVerification.setVerified(true);
            otpVerification.setAttempts(otpVerification.getAttempts() + 1);
            otpVerificationRepository.save(otpVerification);
            log.info("OTP verification successful");
            return true;
        } else {
            int newAttempts = otpVerification.getAttempts() + 1;
            otpVerification.setAttempts(newAttempts);

            if (newAttempts >= 5) {
                // Rule 7: Block OTP retry temporarily after max attempts
                otpVerification.setBlockedUntil(now.plusMinutes(15));
                otpVerificationRepository.save(otpVerification);
                log.warn("OTP attempt limit reached");
                throw new OtpException("Invalid OTP code. Max attempts exceeded. This phone number has been temporarily blocked for 15 minutes");
            } else {
                otpVerificationRepository.save(otpVerification);
                throw new OtpException("Invalid OTP code. Remaining attempts: " + (5 - newAttempts));
            }
        }
    }
}
