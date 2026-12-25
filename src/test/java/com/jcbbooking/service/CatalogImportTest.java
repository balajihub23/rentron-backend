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
        for (var row : CatalogImport.entries()) {
            if (row.percent()!=100) continue;
            long id = all.size()+1;
            db.update("INSERT INTO products VALUES (?,?)",id,row.template());
            all.put(id,Product.builder().id(id).code(row.template()).productType(row.type()).active(true).build());
            prices.put(id,Pricing.builder().productId(id).perHourPrice(1000d).perKmPrice(10d).active(true).build());
        }
        when(products.findByCode(anyString())).thenAnswer(i -> all.values().stream().filter(p -> p.getCode().equals(i.getArgument(0))).findFirst());
        when(products.findById(anyLong())).thenAnswer(i -> Optional.ofNullable(all.get(i.getArgument(0,Object.class))));
        when(products.save(any(Product.class))).thenAnswer(i -> {
            Product p = i.getArgument(0);
            if (p.getId()==null) p.setId(1L+all.size());
            all.put(p.getId(),p);
            return p;
        });
        when(rates.findByProductId(anyLong())).thenAnswer(i -> Optional.ofNullable(prices.get(i.getArgument(0,Object.class))));
        when(rates.findByProductIdAndActiveTrue(anyLong())).thenAnswer(i -> Optional.ofNullable(prices.get(i.getArgument(0,Object.class))));
        when(rates.save(any(Pricing.class))).thenAnswer(i -> {
            Pricing rate = i.getArgument(0);
            prices.put(rate.getProductId(),rate);
            return rate;
        });
        var service = new CatalogImport(products,rates,db,new UploadFolder(folder.toString()));
        service.install();
        prices.get(12L).setPerKmPrice(77d);
        service.install();
        assertEquals(77d,prices.get(12L).getPerKmPrice());
        assertEquals(72,all.size());
        assertEquals(72,prices.size());
        assertEquals(72,db.queryForObject("SELECT COUNT(*) FROM vehicle_models WHERE booking_product_id IS NOT NULL",Integer.class));
        assertEquals(16,db.queryForObject("SELECT COUNT(*) FROM vehicle_sub_models",Integer.class));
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
