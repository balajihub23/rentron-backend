package com.jcbbooking.service;

import com.jcbbooking.config.UploadFolder;
import com.jcbbooking.model.Product;
import com.jcbbooking.repository.ProductRepository;
import com.jcbbooking.repository.PricingRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.util.*;
import java.nio.file.*;
import static org.mockito.Mockito.*;
import org.junit.jupiter.api.Test;
import com.jcbbooking.model.Pricing;
import static org.junit.jupiter.api.Assertions.*;

class CatalogImportTest {
    @Test void repeatImport(@org.junit.jupiter.api.io.TempDir Path folder) throws Exception {
        var db = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:catalog;MODE=MySQL;DB_CLOSE_DELAY=-1"));
        db.execute("CREATE TABLE products(id BIGINT,code VARCHAR)");
        String columns = "id BIGINT AUTO_INCREMENT PRIMARY KEY,name VARCHAR,code VARCHAR UNIQUE,description VARCHAR,icon_url VARCHAR,display_order INT,active BOOLEAN,created_at TIMESTAMP,updated_at TIMESTAMP";
        db.execute("CREATE TABLE vehicle_types("+columns+")");
        db.execute("CREATE TABLE vehicle_models("+columns+",vehicle_type_id BIGINT,archived_at TIMESTAMP,booking_product_id BIGINT,seat_count INT)");
        db.execute("CREATE TABLE vehicle_sub_models("+columns+",vehicle_model_id BIGINT,manufacturer VARCHAR,machine_class VARCHAR)");
        var products = mock(ProductRepository.class);
        var rates = mock(PricingRepository.class);
        Map<Long,Product> all = new HashMap<>();
        Map<Long,Pricing> prices = new HashMap<>();
        var sequence = new java.util.concurrent.atomic.AtomicLong();
        when(products.findByCode(anyString())).thenAnswer(i -> all.values().stream().filter(p -> p.getCode().equals(i.getArgument(0))).findFirst());
        when(products.findById(anyLong())).thenAnswer(i -> Optional.ofNullable(all.get(i.getArgument(0,Object.class))));
        when(products.save(any(Product.class))).thenAnswer(i -> {
            Product p = i.getArgument(0);
            if (p.getId()==null) {
                p.setId(sequence.incrementAndGet());
                db.update("INSERT INTO products VALUES (?,?)",p.getId(),p.getCode());
            }
            all.put(p.getId(),p);
            return p;
        });
        when(rates.findByProductId(anyLong())).thenAnswer(i -> Optional.ofNullable(prices.get(i.getArgument(0,Object.class))));
        when(rates.save(any(Pricing.class))).thenAnswer(i -> {
            Pricing rate = i.getArgument(0);
            prices.put(rate.getProductId(),rate);
            return rate;
        });
        var service = new CatalogImport(products,rates,db,new UploadFolder(folder.toString()));
        service.install();
        assertEquals(19,db.queryForObject("SELECT COUNT(*) FROM vehicle_types",Integer.class));
        assertEquals(72,all.size());
        assertEquals(72,prices.size());
        Long excavator = products.findByCode("HEAVY_EXCAVATOR").orElseThrow().getId();
        assertEquals(2000d,prices.get(excavator).getPerHourPrice());
        assertEquals(16000d,prices.get(excavator).getDailyRate());
        Long bike = products.findByCode("PROD_BIKE").orElseThrow().getId();
        assertEquals(7.5d,prices.get(bike).getPerKmPrice());
        prices.get(bike).setPerKmPrice(77d);
        prices.remove(excavator);
        all.remove(excavator);
        db.update("DELETE FROM products WHERE id=?",excavator);
        Long mini = products.findByCode("PROD_MINI").orElseThrow().getId();
        prices.remove(mini);
        Long premium = products.findByCode("RT_BIKE_PREMIUM_BIKE").orElseThrow().getId();
        prices.remove(premium);
        service.install();
        Long restored = products.findByCode("HEAVY_EXCAVATOR").orElseThrow().getId();
        assertNotEquals(excavator,restored);
        assertEquals(restored,db.queryForObject("SELECT booking_product_id FROM vehicle_models WHERE code='RT_EXCAVATOR_HEAVY'",Long.class));
        assertEquals(2000d,prices.get(restored).getPerHourPrice());
        assertEquals(16d,prices.get(mini).getPerKmPrice());
        assertEquals(77d,prices.get(bike).getPerKmPrice());
        assertEquals(96.25d,prices.get(premium).getPerKmPrice());
        service.install();
        assertEquals(72,all.size());
        assertEquals(72,prices.size());
        assertEquals(72,db.queryForObject("SELECT COUNT(*) FROM vehicle_models WHERE booking_product_id IS NOT NULL",Integer.class));
        assertEquals(16,db.queryForObject("SELECT COUNT(*) FROM vehicle_sub_models",Integer.class));
        assertTrue(service.applyChennaiRates().startsWith("Updated 72 "));
        assertEquals(7.5d, prices.get(bike).getPerKmPrice());
        assertEquals(24d, prices.get(products.findByCode("RT_TEMPO_TATA_ACE_TYPE").orElseThrow().getId()).getPerKmPrice());
        var engine = new com.jcbbooking.service.impl.PricingServiceImpl(products, rates, null);
        Long jcb = products.findByCode("JCB_3DX").orElseThrow().getId();
        assertEquals(9800d,engine.calculatePrice(jcb,0d,8d,0d).get("subtotal"));
        assertEquals(190d,engine.calculatePrice(mini,10d,0.5,0d).get("subtotal"));
        for (var row : CatalogImport.entries()) assertTrue(Files.size(folder.resolve(row.image().substring(9)))>0);
    }

    @Test void coverage() throws Exception {
        var rows = CatalogImport.entries();
        assertEquals(72, rows.size());
        assertEquals(72, rows.stream().map(CatalogImport.Entry::code).distinct().count());
        assertEquals(19, rows.stream().map(CatalogImport.Entry::parent).distinct().count());
        assertEquals(16, rows.stream().filter(r -> r.parent().equals("JCB")).mapToInt(r -> r.capacity().split(",").length).sum());
        for (var row : rows) {
            assertNotNull(getClass().getResource("/catalog/" + row.icon() + ".png"));
            assertTrue(row.code().length() <= 50);
        }
    }
    @Test void derivesIndependentRates() {
        Pricing template = Pricing.builder().id(1L).productId(2L).perKmPrice(9.5).basePrice(100.0)
                .bookingFee(18.0).perHourPrice(850.0).dailyRate(6800.0).build();
        Pricing rate = CatalogImport.derive(template,3L,105);
        assertNull(rate.getId());
        assertEquals(3L,rate.getProductId());
        assertEquals(9.98,rate.getPerKmPrice());
        assertEquals(105.0,rate.getBasePrice());
        assertEquals(892.5,rate.getPerHourPrice());
        assertEquals(7140.0,rate.getDailyRate());
        assertEquals(18.0,rate.getBookingFee());
        assertEquals(100.0,template.getBasePrice());
    }
}
