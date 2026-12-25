package com.jcbbooking.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.Locale;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class DriverEmail {
    private final JdbcTemplate db;
    private static final Pattern EMAIL = Pattern.compile(
        "^(?=.{1,64}@)[a-z0-9!#$%&'*+/=?^_{|}~-]+(?:[.][a-z0-9!#$%&'*+/=?^_{|}~-]+)*@" +
        "(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?[.])+[a-z]{2,63}$");

    public String validate(String input, String phone) {
        String email = input == null ? "" : input.trim().toLowerCase(Locale.ROOT);
        if (email.isEmpty()) return "Email address is required.";
        if (email.length() > 150 || !EMAIL.matcher(email).matches()) return "Enter a valid email address.";
        var owners = db.queryForList("""
            SELECT phone FROM users WHERE LOWER(TRIM(email))=?
            UNION ALL SELECT phone FROM drivers WHERE LOWER(TRIM(email))=?
            UNION ALL SELECT phone FROM partner_approvals WHERE LOWER(TRIM(email))=?
            """, String.class, email, email, email);
        for (String owner : owners) {
            if (owner == null || phone == null || !mobile(owner).equals(mobile(phone)))
                return "This email address is already registered. Use a different email.";
        }
        return null;
    }

    private String mobile(String phone) {
        return phone.replaceAll("[^0-9]", "").replaceFirst("^91(?=[0-9]{10}$)", "");
    }
}
