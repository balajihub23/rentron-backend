package com.jcbbooking;

import com.jcbbooking.model.Driver;
import com.jcbbooking.service.DriverEmail;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;

class DriverOnboardingTest {
    @Test void partialProfileUpdates() {
        var mapper = new tools.jackson.databind.ObjectMapper();
        for (String suffix : new String[]{"", ",\"workEligible\":null", ",\"workEligible\":true"}) {
            Driver driver = mapper.readValue("{\"vehicleModelId\":3" + suffix + "}", Driver.class);
            assertEquals(3L, driver.getVehicleModelId());
            assertFalse(Boolean.TRUE.equals(driver.getWorkEligible()));
        }
    }

    @Test void emailOwnership() {
        var db = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:email;DB_CLOSE_DELAY=-1"));
        DriverEmail emails = new DriverEmail(db);
        assertNotNull(emails.validate("", "1"));
        assertNotNull(emails.validate("abc@bad", "1"));
        for (String table : new String[]{"users","drivers","partner_approvals"}) {
            db.execute("create table " + table + "(email varchar, phone varchar)");
            db.update("insert into " + table + " values (?,?)",table+"@test.com","+919123456789");
        }
        for (String table : new String[]{"users","drivers","partner_approvals"}) {
            assertNotNull(emails.validate(table+"@TEST.com", "9123456780"));
            assertNull(emails.validate(table+"@test.com", "9123456789"));
        }
    }
}
