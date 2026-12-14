package com.jcbbooking;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.util.TimeZone;

@SpringBootApplication
@EnableScheduling
@EnableAsync
public class JcbBookingApplication {

    public static void main(String[] args) {
        // Pin the JVM timezone so every instance (local dev, prod, future nodes)
        // writes identical wall-clock times into the shared DB. Offer expiry and
        // dispatch windows compare LocalDateTime across instances — a timezone
        // mismatch silently expires every offer.
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"));
        System.setProperty("user.timezone", "Asia/Kolkata");
        SpringApplication.run(JcbBookingApplication.class, args);
    }
}
