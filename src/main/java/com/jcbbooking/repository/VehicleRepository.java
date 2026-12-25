package com.jcbbooking.repository;

import com.jcbbooking.model.Vehicle;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface VehicleRepository extends JpaRepository<Vehicle, Long> {

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select v from Vehicle v where v.id = :id")
    java.util.Optional<Vehicle> findForUpdate(@org.springframework.data.repository.query.Param("id") Long id);

    @org.springframework.data.jpa.repository.Query("select v from Vehicle v where v.fleetOperatorId = ?1 or (?2 = false and v.driverId = ?1 and v.fleetOperatorId is null) order by v.createdAt desc")
    List<Vehicle> forWork(Long driverId, boolean fleetOnly);

    List<Vehicle> findByDriverIdOrInvitedDriverIdOrFleetOperatorId(Long owner, Long invited, Long assigned);

    boolean existsByFleetOperatorId(Long id);

    List<Vehicle> findByUserIdOrderByCreatedAtDesc(Long userId);

    List<Vehicle> findByDriverIdOrderByCreatedAtDesc(Long driverId);

    List<Vehicle> findByStatusOrderByCreatedAtDesc(String status);

    List<Vehicle> findAllByOrderByCreatedAtDesc();

    @org.springframework.data.jpa.repository.Query("SELECT v FROM Vehicle v WHERE " +
           "(:userId IS NOT NULL AND v.userId = :userId) OR " +
           "(:driverId IS NOT NULL AND v.driverId = :driverId)")
    List<Vehicle> findByUserIdOrDriverId(@org.springframework.data.repository.query.Param("userId") Long userId, @org.springframework.data.repository.query.Param("driverId") Long driverId);
}
