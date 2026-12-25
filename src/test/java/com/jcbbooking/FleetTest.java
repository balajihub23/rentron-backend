package com.jcbbooking;

import com.jcbbooking.controller.DriverProfileController;
import com.jcbbooking.dto.LoginRequest;
import com.jcbbooking.model.*;
import com.jcbbooking.repository.*;
import com.jcbbooking.security.CustomUserDetails;
import com.jcbbooking.security.jwt.JwtTokenProvider;
import com.jcbbooking.service.*;
import com.jcbbooking.service.impl.AuthServiceImpl;
import com.jcbbooking.websocket.WebSocketNotificationService;
import org.junit.jupiter.api.Test;
import org.mockito.*;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FleetTest {
    @Mock ContractorRepository contractors;
    @Mock DriverRepository drivers;
    @Mock VehicleRepository vehicles;
    @Mock UserRepository users;
    @Mock PartnerApprovalRepository approvals;
    @Mock BookingRepository bookings;
    @Mock UserNotificationRepository notices;
    @Mock WebSocketNotificationService socket;
    @Mock com.jcbbooking.service.FcmNotificationService push;
    @Mock MenuService menu;
    @Mock JwtTokenProvider jwt;
    @Mock OtpService otp;
    @Mock RefreshTokenRepository tokens;
    @Mock DriverEmail emails;
    @InjectMocks DriverProfileController profiles;
    @InjectMocks AuthServiceImpl auth;
    @InjectMocks FleetService fleet;

    @Test void mobileLoginAndDraftSave() throws Exception {
        try (var mocks = MockitoAnnotations.openMocks(this)) {
            var user = User.builder().id(12L).phone("9000000001").role(Role.DRIVER).active(true).build();
            var driver = Driver.builder().id(4L).userId(12L).phone(user.getPhone()).status("DRAFT").fullName("Driver (0001)").build();
            when(users.findByPhone(user.getPhone())).thenReturn(Optional.of(user));
            when(users.findById(12L)).thenReturn(Optional.of(user));
            when(drivers.findByUserId(12L)).thenReturn(Optional.of(driver));
            when(drivers.findByPhone(user.getPhone())).thenReturn(Optional.of(driver));
            when(drivers.save(driver)).thenReturn(driver);
            var request = LoginRequest.builder().loginType("PHONE_OTP").deviceType("MOBILE").phone(user.getPhone()).otp("000000").build();
            assertEquals(Role.DRIVER, auth.login(request).getRole());
            var update = Driver.builder().fullName("  Test Owner  ").email("Owner@example.com").selectedRole("FLEET_OWNER").build();
            assertTrue(profiles.updateMyProfile(update,new CustomUserDetails(user)).getStatusCode().is2xxSuccessful());
            assertEquals("Test Owner",driver.getFullName());
            assertEquals("owner@example.com",driver.getEmail());
            assertEquals(driver.getFullName(),user.getFullName());
            verify(drivers).save(driver);
            driver.setStatus("ACTIVE");
            user.setRole(Role.CONTRACTOR);
            assertEquals(Role.CONTRACTOR,auth.login(request).getRole());
            driver.setSelectedRole("DRIVER");
            assertThrows(com.jcbbooking.exception.AuthenticationException.class, () -> auth.login(request));
        }
    }

    @Test void invitationLifecycle() throws Exception {
        try (var mocks = MockitoAnnotations.openMocks(this)) {
            var owner = Driver.builder().id(1L).userId(11L).selectedRole("FLEET_OWNER").status("ACTIVE").build();
            var driver = Driver.builder().id(2L).userId(12L).phone("9000000002").operationType("FLEET").vehicleModelId(4L).status("ACTIVE").build();
            var car = Vehicle.builder().id(7L).driverId(1L).vehicleModelId(4L).regNumber("TEST").status("APPROVED").build();
            for (Driver d : List.of(owner,driver)) {
                when(drivers.findByUserId(d.getUserId())).thenReturn(Optional.of(d));
                when(drivers.findById(d.getId())).thenReturn(Optional.of(d));
            }
            var account = User.builder().id(12L).build();
            when(users.findById(12L)).thenReturn(Optional.of(account));
            when(users.findById(11L)).thenReturn(Optional.of(User.builder().id(11L).build()));
            when(drivers.lockById(driver.getId())).thenReturn(Optional.of(driver));
            when(contractors.findByUserId(11L)).thenReturn(Optional.of(Contractor.builder().id(44L).build()));
            when(drivers.findByEmailIgnoreCase("driver@example.org")).thenReturn(Optional.of(driver));
            when(drivers.findByPhone(driver.getPhone())).thenReturn(Optional.of(driver));
            when(vehicles.findForUpdate(7L)).thenReturn(Optional.of(car));
            TransactionSynchronizationManager.initSynchronization();
            try {
                fleet.change(11L,7L,"invite-operator","driver@example.org");
                assertNull(car.getFleetOperatorId());
                assertThrows(IllegalArgumentException.class, () -> fleet.change(11L,7L,"accept-operator",""));
                fleet.change(12L,7L,"decline-operator","");
                assertNull(car.getInvitedDriverId());
                fleet.change(11L,7L,"invite-operator",driver.getPhone());
                fleet.change(12L,7L,"accept-operator","");
                assertEquals(2L,car.getFleetOperatorId());
                assertEquals(44L, account.getContractorId());
                when(vehicles.findById(7L)).thenReturn(Optional.of(car));
                assertTrue(fleet.detail(12L,7L).isEmpty());
                var now = java.time.LocalDateTime.now();
                driver.setLatitude(13.1);
                driver.setLongitude(80.1);
                driver.setLocationUpdatedAt(now);
                when(bookings.fleetActivity(any(),any())).thenReturn(java.util.List.of(
                    com.jcbbooking.model.Booking.builder().id(17L).driverId(2L).status("STARTED").createdAt(now)
                        .dropLatitude(13.2).dropLongitude(80.2).build()));
                var detail = fleet.detail(11L,7L).orElseThrow();
                assertEquals(13.1, detail.operator().latitude());
                assertEquals(13.2, detail.targetLat());
                driver.setLocationUpdatedAt(now.minusMinutes(4));
                assertNull(fleet.detail(11L,7L).orElseThrow().operator().latitude());
                assertEquals(1L,car.getDriverId());
                driver.setIsOnline(true);
                assertThrows(IllegalArgumentException.class, () -> fleet.change(11L,7L,"release-operator",""));
                driver.setIsOnline(false);
                fleet.change(11L,7L,"release-operator","");
                assertNull(car.getFleetOperatorId());
                assertTrue(fleet.detail(11L,7L).isEmpty());
                TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCommit());
                verify(push,times(2)).sendNotificationToUser(eq(12L),anyString(),anyString(),anyMap());
                verify(notices,times(5)).save(any());
            } finally {
                TransactionSynchronizationManager.clearSynchronization();
            }
        }
    }
}
