package com.jcbbooking.service;

import com.jcbbooking.model.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;

@Service
@RequiredArgsConstructor
public class VehicleCatalog {
    private final JdbcTemplate jdbc;

    public record Option(Long type, Long model, Long sub, Long product, String typeName,
                         String modelName, String subName, String code, String modelCode) {
        public boolean supports(Product p) {
            if (product != null) return product.equals(p.getId());
            String key = normalize(modelCode);
            String label = normalize(modelName);
            String category = normalize(p.getCategory());
            String name = normalize(p.getName());
            if (model == null) return BookingAssignmentService.isVehicleTypeMatch(typeName, p.getCategory());
            if (key.equals(normalize(p.getCode())) || label.equals(name) || label.equals(category)) return true;
            if ("MACHINERY".equalsIgnoreCase(code)) {
                return ("BACKHOE".equals(key) && category.contains("BACKHOE"))
                        || ("CRANES".equals(key) && category.contains("CRANE"));
            }
            if ("CAR".equalsIgnoreCase(code)) {
                return (label.contains("SUV") && category.equals("SUV"))
                    || (label.contains("SEDAN") && category.equals("SEDAN"))
                    || (label.contains("MINI") && category.equals("HATCHBACK"));
            }
            return BookingAssignmentService.isVehicleTypeMatch(typeName, p.getCategory());
        }
        public boolean matches(Driver d) {
            if (d.getVehicleTypeId() != null && !type.equals(d.getVehicleTypeId())) return false;
            if (d.getVehicleModelId() != null) {
                return Objects.equals(model, d.getVehicleModelId()) && Objects.equals(sub, d.getVehicleSubModelId());
            }
            if (!typeName.equalsIgnoreCase(d.getSelectedVehicleType()) && !code.equalsIgnoreCase(d.getSelectedVehicleType())) return false;
            return model == null || (subName != null ? subName : modelName).equalsIgnoreCase(d.getSelectedMachineryModel());
        }
    }

    private static String normalize(String value) {
        return value == null ? "" : value.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    public List<Option> active() {
        return jdbc.query("""
                SELECT t.id, m.id, s.id, m.booking_product_id, t.name, m.name, s.name, t.code, m.code
                FROM vehicle_types t
                LEFT JOIN vehicle_models m ON m.vehicle_type_id=t.id AND m.active=1 AND m.archived_at IS NULL
                LEFT JOIN vehicle_sub_models s ON s.vehicle_model_id=m.id AND s.active=1
                WHERE t.active=1
                """, (rs, i) -> new Option(rs.getObject(1, Long.class), rs.getObject(2, Long.class),
                        rs.getObject(3, Long.class), rs.getObject(4, Long.class), rs.getString(5),
                        rs.getString(6), rs.getString(7), Objects.toString(rs.getString(8), ""), rs.getString(9)));
    }

    public static boolean eligible(List<Option> options, Driver d, Product p, Long model, Long sub) {
        if (p == null || Boolean.FALSE.equals(p.getActive())) return false;
        if (model != null || d.getVehicleTypeId() != null || d.getVehicleModelId() != null) {
            return options.stream().anyMatch(o -> (model == null || model.equals(o.model()))
                    && (sub == null || sub.equals(o.sub())) && o.matches(d) && o.supports(p));
        }
        // Drivers registered before vehicle master IDs were added.
        var known = options.stream().filter(o -> o.model() != null && o.matches(d)).toList();
        if (!known.isEmpty()) return known.stream().anyMatch(o -> o.supports(p));
        String type = d.getSelectedVehicleType();
        if (type == null || type.isBlank()) return false;
        String category = p.getCategory();
        if ("CAR".equalsIgnoreCase(type)) {
            String name = normalize(d.getSelectedMachineryModel());
            if (name.matches(".*(SUV|INNOVA|XUV|ERTIGA).*")) return "SUV".equalsIgnoreCase(category);
            if (name.matches(".*(SEDAN|DZIRE|ETIOS).*")) return "SEDAN".equalsIgnoreCase(category);
            return "HATCHBACK".equalsIgnoreCase(category) || "CAR".equalsIgnoreCase(category);
        }
        return BookingAssignmentService.isVehicleTypeMatch(type, category)
                || ("MACHINERY".equalsIgnoreCase(type) && "HEAVY_EQUIPMENT".equalsIgnoreCase(p.getProductType()));
    }
}
