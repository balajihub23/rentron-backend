package com.jcbbooking.service;

import com.jcbbooking.dto.*;

public interface AuthService {

    record OtpDispatch(String code, boolean smsAccepted) {
        @Override public String toString() { return "OtpDispatch[redacted]"; }
    }

    OtpDispatch sendOtp(SendOtpRequest request);

    AuthResponse verifyOtpLogin(VerifyOtpRequest request);

    AuthResponse login(LoginRequest request);

    AuthResponse refreshToken(RefreshTokenRequest request);

    void logout(String refreshToken);

    void resetPassword(ResetPasswordRequest request);
}
