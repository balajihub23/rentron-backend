package com.jcbbooking.service;

import com.jcbbooking.model.Pricing;
import com.jcbbooking.model.Product;
import java.util.List;

/** Shared seed data for first startup and explicit recovery through the admin import. */
public record CatalogDefault(String name, String code, String category, String description,
                             double base, double unit, double minimum, String icon) {
    public static final List<CatalogDefault> ALL = List.of(
            new CatalogDefault("Auto", "PROD_AUTO", "AUTO", "Reliable 3-wheeler auto rickshaw", 5, 25, 50, null),
            new CatalogDefault("Bike", "PROD_BIKE", "BIKE", "Fastest two-wheeler city bike ride", 8, 7.5, 25, null),
            new CatalogDefault("Scooter", "PROD_SCOOTER", "BIKE", "Easy city gearless scooter ride", 9, 8, 28, null),
            new CatalogDefault("Mini", "PROD_MINI", "HATCHBACK", "Affordable and compact 4-seater hatchback", 30, 16, 65, null),
            new CatalogDefault("Prime Sedan", "PROD_SEDAN", "SEDAN", "Spacious top-rated sedans with extra legroom", 40, 18, 80, null),
            new CatalogDefault("Prime SUV", "PROD_SUV", "SUV", "Spacious 6-seater premium SUVs", 55, 23, 105, null),
            new CatalogDefault("JCB 3DX Super Eco", "JCB_3DX", "Backhoe Loader", "Versatile heavy equipment for excavation, trenching, loading, and earthmoving.", 1225, 9800, 0, "🚜"),
            new CatalogDefault("Mini Excavator (3-5 Ton)", "MINI_EXCAVATOR", "Excavator", "Ideal for urban sites, landscaping, narrow trenching, and utility works.", 950, 7600, 0, "🏗️"),
            new CatalogDefault("Heavy Excavator (20 Ton)", "HEAVY_EXCAVATOR", "Excavator", "Heavy duty crawler excavator for mining, quarrying, and foundation excavation.", 2000, 16000, 0, "🏗️"),
            new CatalogDefault("Vibratory Soil Roller", "ROAD_ROLLER", "Compactor", "Used for soil compaction, road base preparation, and asphalt rolling.", 1250, 10000, 0, "🚜"),
            new CatalogDefault("Hydraulic Mobile Crane", "MOBILE_CRANE", "Crane", "For heavy lifting, structural erection, and equipment placing.", 1500, 12000, 0, "🏗️")
    );

    private boolean ride() {
        return code.startsWith("PROD_");
    }

    public Product product() {
        return Product.builder().name(name).code(code).category(category).description(description)
                .productType(ride() ? "RIDE" : "HEAVY_EQUIPMENT").imageUrl(icon).active(true).build();
    }

    public Pricing pricing(Long productId) {
        var builder = Pricing.builder().productId(productId).basePrice(base).taxPercentage(5.0).active(true);
        if (ride()) {
            return builder.pricingModel("RIDE").chargingMethod("HOURLY").minimumFare(minimum)
                    .perKmPrice(unit).bookingFee(0.0).build();
        }
        return builder.pricingModel("HEAVY_EQUIPMENT").chargingMethod("HOURLY_DAILY")
                .perHourPrice(base).dailyRate(unit).basePrice(0.0).operatorCharge(0.0).bookingFee(0.0).build();
    }
}
