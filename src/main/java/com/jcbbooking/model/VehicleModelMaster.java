package com.jcbbooking.model;

import jakarta.persistence.*;

/** Maps the additional columns of the existing JDBC-managed vehicle_models table. */
@Entity
@Table(name = "vehicle_models")
public class VehicleModelMaster {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "booking_product_id")
    private Long bookingProductId;
    @Column(name = "seat_count")
    private Integer seatCount;
    @Column(name = "archived_at")
    private java.time.LocalDateTime archivedAt;
}
