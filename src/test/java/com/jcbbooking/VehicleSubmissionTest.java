package com.jcbbooking;

import com.jcbbooking.model.Driver;
import com.jcbbooking.model.Vehicle;
import com.jcbbooking.repository.DriverRepository;
import com.jcbbooking.repository.VehicleRepository;
import com.jcbbooking.service.VehicleService;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VehicleSubmissionTest {
    private final VehicleRepository vehicles = mock(VehicleRepository.class);
    private final DriverRepository drivers = mock(DriverRepository.class);
    private final org.springframework.jdbc.core.JdbcTemplate db = new org.springframework.jdbc.core.JdbcTemplate(
        new org.springframework.jdbc.datasource.DriverManagerDataSource("jdbc:h2:mem:" + java.util.UUID.randomUUID() + ";DB_CLOSE_DELAY=-1"));
    private final VehicleService service = new VehicleService(vehicles, null, null, drivers, db);

    @org.junit.jupiter.api.BeforeEach void setup() {
        db.execute("create table drivers(id bigint primary key)");
        db.execute("insert into drivers values (7),(8)");
        db.execute("create table vehicles(id bigint,driver_id bigint,user_id bigint,reg_number varchar)");
        db.execute("insert into vehicles values(1,7,9,'tn-22 ab 1234')");
    }

    @Test void verifiedVehicleCannotBeEditedOrResubmitted() {
        for (String status : java.util.List.of("APPROVED", "Active")) {
            Vehicle verified = Vehicle.builder().id(1L).status(status).regNumber("TN22AB1234").build();
            when(vehicles.findForUpdate(1L)).thenReturn(Optional.of(verified));
            Vehicle change = Vehicle.builder().status("DRAFT").regNumber("TN22AB5678").insuranceUrl("").build();
            assertEquals(409, assertThrows(VehicleService.RegistrationException.class,
                    () -> service.updateVehicle(1L, change)).status);
            assertEquals("TN22AB1234",verified.getRegNumber());
            assertEquals(status,verified.getStatus());
        }
        Vehicle posted = Vehicle.builder().id(1L).regNumber("TN22AB5678").build();
        assertThrows(VehicleService.RegistrationException.class, () -> service.createVehicle(posted));
        verify(vehicles,never()).save(any());
    }

    @Test void checksOwnerOnCreateAndEdit() {
        Vehicle duplicate = Vehicle.builder().driverId(7L).regNumber("TN22AB1234").build();
        assertEquals(409,assertThrows(VehicleService.RegistrationException.class, () -> service.createVehicle(duplicate)).status);
        when(vehicles.findForUpdate(2L)).thenReturn(Optional.of(Vehicle.builder().id(2L).driverId(7L).build()));
        assertEquals(409,assertThrows(VehicleService.RegistrationException.class, () -> service.updateVehicle(2L, duplicate)).status);
        duplicate.setDriverId(8L);
        duplicate.setRegNumber("tn 22-ab1234");
        when(vehicles.save(any())).thenAnswer(call -> call.getArgument(0));
        assertEquals("TN22AB1234",service.createVehicle(duplicate).getRegNumber());
        duplicate.setRegNumber("ABC");
        assertEquals(400,assertThrows(VehicleService.RegistrationException.class, () -> service.createVehicle(duplicate)).status);
    }

    @Test void submissionUsesRegisteredIdentityAndRequiresAllDocuments() {
        Vehicle row = Vehicle.builder().id(1L).driverId(7L).status("DRAFT").build();
        Driver owner = Driver.builder().id(7L).userId(9L).fullName("Test Operator").phone("1234567890").build();
        when(drivers.findById(7L)).thenReturn(Optional.of(owner));
        when(vehicles.findForUpdate(1L)).thenReturn(Optional.of(row));
        when(vehicles.findById(1L)).thenReturn(Optional.of(row));
        when(vehicles.save(row)).thenReturn(row);
        Vehicle details = Vehicle.builder().regNumber("TN22AB1234").machineClass("Car").chassisVin("VIN")
            .rcFrontUrl("front").rcBackUrl("back").insuranceUrl("insurance").status("APPROVED").build();
        service.updateVehicle(1L, details);
        assertEquals("DRAFT", row.getStatus());
        assertNull(row.getSubmittedOn());
        assertEquals(owner.getFullName(), row.getDriverName());
        assertEquals(owner.getPhone(), row.getDriverPhone());
        assertThrows(IllegalArgumentException.class, () -> service.activateVehicle(1L, 9L));
        details.setFrontPhotoUrl("photo");
        details.setInsurancePolicyNumber("POL-123");
        details.setInsuranceProvider("Test Insurer");
        service.updateVehicle(1L, details);
        assertEquals("UNDER_REVIEW", row.getStatus());
        assertNotNull(row.getSubmittedOn());
        assertEquals("POL-123", row.getInsurancePolicyNumber());
        assertEquals("Test Insurer", row.getInsuranceProvider());
        assertFalse(row.getIsActive());
    }
}
