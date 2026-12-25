package com.jcbbooking.service;

import com.jcbbooking.config.UploadFolder;
import com.jcbbooking.model.Pricing;
import com.jcbbooking.model.Product;
import com.jcbbooking.repository.PricingRepository;
import com.jcbbooking.repository.ProductRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.BeanUtils;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.math.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

@Service
@RequiredArgsConstructor
public class CatalogImport {
    private final ProductRepository products;
    private final PricingRepository rates;
    private final JdbcTemplate db;
    private final UploadFolder uploads;

    record Entry(String parent, String name, String capacity, String template, int percent, String icon) {
        String code() { return "RT_" + slug(parent + "_" + name); }
        String type() { return template.startsWith("PROD_") ? "RIDE" : "HEAVY_EQUIPMENT"; }
        String description() {
            if (capacity.equals("Payload")) return "Payload-based";
            return seats() == null ? parent + " · " + name : capacity + " seats";
        }
        Integer seats() {
            return capacity.matches("[0-9]+(-[0-9]+)?") ? Integer.valueOf(capacity.substring(capacity.lastIndexOf('-')+1)) : null;
        }
        String image() { return "/uploads/vehicle-icons/rentron-" + icon + "-v1.png"; }
    }

    static String slug(String value) { return value.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "_"); }

    static List<Entry> entries() throws IOException {
        return new ClassPathResource("catalog/vehicles.psv").getContentAsString(StandardCharsets.UTF_8)
                .lines().filter(s -> !s.isBlank()).map(s -> {
                    String[] f = s.split("[|]");
                    return new Entry(f[0],f[1],f[2],f[3],Integer.parseInt(f[4]),f[5]);
                }).toList();
    }

    private static Double scale(Double value, int percent) {
        return value == null ? null : BigDecimal.valueOf(value).multiply(BigDecimal.valueOf(percent,2))
                .setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    static Pricing derive(Pricing source, Long productId, int percent) {
        Pricing rate = new Pricing();
        BeanUtils.copyProperties(source, rate, "id","productId","createdAt","updatedAt");
        rate.setProductId(productId);
        rate.setBasePrice(scale(source.getBasePrice(), percent));
        rate.setMinimumFare(scale(source.getMinimumFare(), percent));
        rate.setPerKmPrice(scale(source.getPerKmPrice(), percent));
        rate.setPerMinutePrice(scale(source.getPerMinutePrice(), percent));
        rate.setPerHourPrice(scale(source.getPerHourPrice(), percent));
        rate.setDailyRate(scale(source.getDailyRate(), percent));
        rate.setExtraHourRate(scale(source.getExtraHourRate(), percent));
        return rate;
    }

    @Transactional(rollbackFor = IOException.class)
    public String install() throws IOException {
        List<Entry> rows = entries();
        Map<String,Pricing> templates = new TreeMap<>();
        for (String key : rows.stream().map(Entry::template).distinct().sorted().toList()) {
            // Serialize simultaneous imports on the same set of template products.
            db.queryForList("SELECT id FROM products WHERE code=? FOR UPDATE", key);
            Pricing rate = products.findByCode(key).filter(p -> Boolean.TRUE.equals(p.getActive()))
                    .flatMap(p -> rates.findByProductIdAndActiveTrue(p.getId()))
                    .orElseThrow(() -> new IllegalStateException("Enable product and pricing for " + key + " before importing."));
            Double unit = key.startsWith("PROD_") ? rate.getPerKmPrice() : rate.getPerHourPrice();
            if (unit == null || unit <= 0) throw new IllegalStateException("Check the unit rate for " + key);
            templates.put(key, rate);
        }
        Path folder = Files.createDirectories(uploads.root().resolve("vehicle-icons"));
        for (String icon : rows.stream().map(Entry::icon).distinct().toList()) {
            Path file = folder.resolve("rentron-" + icon + "-v1.png");
            if (!Files.exists(file)) {
                try (var input = new ClassPathResource("catalog/" + icon + ".png").getInputStream()) {
                    Files.copy(input, file);
                }
            }
        }
        int order = 0;
        Map<String,Long> parents = new LinkedHashMap<>();
        for (Entry row : rows) {
            long parent = parents.computeIfAbsent(row.parent(), key -> parent(row, parents.size()+1));
            long model = model(row, parent, ++order, templates.get(row.template()));
            if (model > 0 && row.parent().equals("JCB")) {
                int index = 0;
                for (String variant : row.capacity().split(",")) {
                    db.update("""
                        INSERT INTO vehicle_sub_models (name,code,description,vehicle_model_id,manufacturer,machine_class,icon_url,display_order,active,created_at,updated_at)
                        SELECT ?,?,?,?,?,?,?,?,1,NOW(),NOW() WHERE NOT EXISTS
                        (SELECT 1 FROM vehicle_sub_models WHERE vehicle_model_id=? AND name=?)
                        """, variant,row.code()+"_"+slug(variant),row.name(),model,"JCB",row.name(),row.image(),++index,model,variant);
                }
            }
        }
        return "Processed " + rows.size() + " models across " + parents.size() + " vehicle types. Existing rates and activation settings retained.";
    }

    private long parent(Entry row, int order) {
        String code = slug(row.parent());
        var ids = db.queryForList("SELECT id FROM vehicle_types WHERE code=? OR name=? ORDER BY (code=?) DESC,id",Long.class,code,row.parent(),code);
        if (!ids.isEmpty()) {
            db.update("UPDATE vehicle_types SET icon_url=? WHERE id=? AND (icon_url IS NULL OR icon_url='')",row.image(),ids.get(0));
            return ids.get(0);
        }
        db.update("INSERT INTO vehicle_types (name,code,description,icon_url,display_order,active,created_at,updated_at) VALUES (?,?,?,?,?,1,NOW(),NOW())",
                row.parent(),code,row.parent(),row.image(),order);
        return db.queryForObject("SELECT id FROM vehicle_types WHERE code=?",Long.class,code);
    }

    private long model(Entry row, long parent, int order, Pricing template) {
        if (!db.queryForList("SELECT id FROM vehicle_models WHERE code=? AND archived_at IS NOT NULL",row.code()).isEmpty()) {
            return -1;
        }
        var matches = db.queryForList("""
                SELECT id,booking_product_id FROM vehicle_models WHERE vehicle_type_id=? AND archived_at IS NULL
                AND (code=? OR name=?) ORDER BY (code=?) DESC,id
                """,parent,row.code(),row.name(),row.code());
        if (matches.size()>1) throw new IllegalStateException("Resolve duplicate models for " + row.name());
        Number linked = matches.isEmpty() ? null : (Number) matches.get(0).get("booking_product_id");
        String code = row.percent()==100 ? row.template() : row.code();
        Product product = linked == null ? products.findByCode(code).orElseGet(() -> Product.builder()
                .code(code).name(row.parent()+" · "+row.name()).productType(row.type())
                .category(row.capacity().equals("Payload") ? "CARGO" : slug(row.parent()))
                .description(row.description()).active(true).build()) : products.findById(linked.longValue()).orElseThrow();
        if (!row.type().equals(product.getProductType())) throw new IllegalStateException("Check product type for " + product.getCode());
        if (product.getImageUrl()==null || product.getImageUrl().isBlank() || product.getImageUrl().matches("[^a-zA-Z0-9/]+")) {
            product.setImageUrl(row.image());
            product = products.save(product);
        }
        long productId = product.getId();
        if (rates.findByProductId(productId).isEmpty()) rates.save(derive(template,productId,row.percent()));
        if (!matches.isEmpty()) {
            long id = ((Number) matches.get(0).get("id")).longValue();
            db.update("""
                    UPDATE vehicle_models SET booking_product_id=?,seat_count=COALESCE(seat_count,?),
                    icon_url=COALESCE(NULLIF(icon_url,''),?),description=COALESCE(NULLIF(description,''),?) WHERE id=?
                    """,productId,row.seats(),row.image(),row.description(),id);
            return id;
        }
        db.update("""
                INSERT INTO vehicle_models (name,code,description,vehicle_type_id,icon_url,display_order,active,booking_product_id,seat_count,created_at,updated_at)
                VALUES (?,?,?,?,?,?,1,?,?,NOW(),NOW())
                """,row.name(),row.code(),row.description(),parent,row.image(),order,productId,row.seats());
        return db.queryForObject("SELECT id FROM vehicle_models WHERE code=?",Long.class,row.code());
    }
}
