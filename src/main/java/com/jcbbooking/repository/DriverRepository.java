package com.jcbbooking.repository;

import com.jcbbooking.model.Driver;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.List;
import java.util.Optional;

@Repository
public interface DriverRepository extends JpaRepository<Driver, Long> {
    @org.springframework.data.jpa.repository.Query("""
        select d from Driver d where d.isOnline = true
        and d.status in ('ACTIVE','APPROVED','ONLINE','VERIFIED','OFFLINE')
        and (d.selectedRole is null or d.selectedRole <> 'FLEET_OWNER')
        and exists (select v.id from Vehicle v where v.status in ('APPROVED','ACTIVE')
            and (v.fleetOperatorId = d.id or (v.driverId = d.id and v.fleetOperatorId is null
                and (d.operationType is null or d.operationType <> 'FLEET')))
            and (d.vehicleModelId is null or v.vehicleModelId = d.vehicleModelId)
            and (d.vehicleSubModelId is null or v.vehicleSubModelId = d.vehicleSubModelId))
        """)
    java.util.List<Driver> onlineWithApprovedVehicle();
    Optional<Driver> findByEmailIgnoreCase(String email);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select d from Driver d where d.id = ?1")
    Optional<Driver> lockById(Long id);

    Optional<Driver> findByPhone(String phone);
    Optional<Driver> findByUserId(Long userId);
    List<Driver> findAllByContractorId(Long contractorId);
    List<Driver> findAllByStatus(String status);
    boolean existsByPhone(String phone);
    boolean existsByLicenseNumber(String licenseNumber);
}
