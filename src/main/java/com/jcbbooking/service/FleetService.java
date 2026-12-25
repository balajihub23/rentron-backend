package com.jcbbooking.service;

import com.jcbbooking.model.Driver;
import com.jcbbooking.model.Vehicle;
import com.jcbbooking.model.UserNotification;
import com.jcbbooking.repository.*;
import com.jcbbooking.websocket.WebSocketNotificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.*;

@Service
@lombok.extern.slf4j.Slf4j
@RequiredArgsConstructor
public class FleetService {
    private final UserRepository users;
    private final ContractorRepository contractors;
    private final DriverRepository drivers;
    private final VehicleRepository vehicles;
    private final BookingRepository bookings;
    private final UserNotificationRepository notifications;
    private final WebSocketNotificationService socket;
    private final FcmNotificationService push;

    public record Job(Long id, String status, java.time.LocalDateTime created, double paid) {}
    public record Detail(Entry operator, Double rating, long minutes, List<Job> jobs,
                         java.time.LocalDateTime gpsTime, Double targetLat, Double targetLng) {}

    @Transactional(readOnly = true)
    public Optional<Detail> detail(Long userId, Long vehicleId) {
        var owner = drivers.findByUserId(userId).orElse(null);
        if (owner == null || !"FLEET_OWNER".equals(owner.getSelectedRole()) || !approved(owner)) return Optional.empty();
        var vehicle = vehicles.findById(vehicleId).orElse(null);
        if (vehicle == null || !owner.getId().equals(vehicle.getDriverId()) || vehicle.getFleetOperatorId() == null)
            return Optional.empty();
        var driver = drivers.findById(vehicle.getFleetOperatorId()).orElse(null);
        if (driver == null) return Optional.empty();
        var today = java.time.LocalDate.now().atStartOfDay();
        var now = java.time.LocalDateTime.now();
        var work = bookings.fleetActivity(List.of(driver.getId()), today).stream()
                .filter(j -> vehicle.getFleetAssignedAt() == null || !j.getCreatedAt().isBefore(vehicle.getFleetAssignedAt()))
                .sorted(Comparator.comparing(com.jcbbooking.model.Booking::getCreatedAt).reversed()).toList();
        var row = entry(vehicle, driver, work, today, true);
        var live = work.stream().filter(j -> j.getId().equals(row.liveJob())).findFirst().orElse(null);
        long minutes = work.stream().filter(j -> j.getRideStartedAt() != null &&
                (j.getRideCompletedAt() != null || j == live)).mapToLong(j -> Math.max(0, java.time.Duration.between(
                    j.getRideStartedAt().isBefore(today) ? today : j.getRideStartedAt(),
                    Objects.requireNonNullElse(j.getRideCompletedAt(), now)).toMinutes())).sum();
        boolean started = live != null && Set.of("STARTED","IN_PROGRESS").contains(live.getStatus());
        return Optional.of(new Detail(row, driver.getRating(), minutes,
                work.stream().map(j -> new Job(j.getId(), j.getStatus(), j.getCreatedAt(),
                    "PAID".equals(j.getPaymentStatus()) && "COMPLETED".equals(j.getStatus()) ?
                    Objects.requireNonNullElse(j.getDriverAmount(), 0.0) : 0.0)).toList(),
                row.latitude() == null ? null : driver.getLocationUpdatedAt(),
                live == null ? null : started ? live.getDropLatitude() : live.getPickupLatitude(),
                live == null ? null : started ? live.getDropLongitude() : live.getPickupLongitude()));
    }

    public record Entry(Long id, String name, String registration, String status,
                        boolean owner, String operator, String state, String phone, String email, String year, String vehicleClass,
                        boolean online, int trips, double earnings, Long liveJob, String destination, Double latitude, Double longitude) {}

    @Transactional(readOnly = true)
    public List<Entry> list(Long userId) {
        Driver me = drivers.findByUserId(userId).orElse(null);
        if (me == null) return List.of();
        Long id = me.getId();
        var rows = vehicles.findByDriverIdOrInvitedDriverIdOrFleetOperatorId(id,id,id);
        Map<Long,Driver> people = new HashMap<>();
        drivers.findAllById(rows.stream().map(FleetService::operator).filter(Objects::nonNull).distinct().toList())
                .forEach(d -> people.put(d.getId(), d));
        var today = java.time.LocalDate.now().atStartOfDay();
        Map<Long,List<com.jcbbooking.model.Booking>> jobs = new HashMap<>();
        if (approved(me) && "FLEET_OWNER".equals(me.getSelectedRole()) && !people.isEmpty())
            bookings.fleetActivity(people.keySet(), today)
                .forEach(job -> jobs.computeIfAbsent(job.getDriverId(), ignored -> new ArrayList<>()).add(job));
        return rows.stream().filter(v -> id.equals(operator(v)) || "FLEET_OWNER".equals(me.getSelectedRole()))
                .map(v -> {
                    Driver driver = people.get(operator(v));
                    var work = !id.equals(v.getDriverId()) ? List.<com.jcbbooking.model.Booking>of() : jobs.getOrDefault(v.getFleetOperatorId(), List.of()).stream()
                            .filter(j -> v.getFleetAssignedAt() == null || !j.getCreatedAt().isBefore(v.getFleetAssignedAt())).toList();
                    return entry(v, driver, work, today, id.equals(v.getDriverId()));
                }).toList();
    }

    private Entry entry(Vehicle v, Driver driver, List<com.jcbbooking.model.Booking> work,
                        java.time.LocalDateTime today, boolean owner) {
                    var finished = work.stream().filter(j -> !j.getCreatedAt().isBefore(today) && "COMPLETED".equals(j.getStatus())).toList();
                    var live = work.stream().filter(j -> List.of("ASSIGNED","ACCEPTED","DRIVER_ON_THE_WAY","ARRIVED","STARTED","IN_PROGRESS").contains(j.getStatus())).findFirst().orElse(null);
                    boolean located = live != null && driver != null && driver.getLocationUpdatedAt() != null &&
                            driver.getLocationUpdatedAt().isAfter(java.time.LocalDateTime.now().minusMinutes(2));
                    return new Entry(v.getId(), v.getVehicleName(), v.getRegNumber(), v.getStatus(),
                            owner, driver == null ? null : driver.getFullName(),
                            v.getFleetOperatorId() != null ? "Assigned" : v.getInvitedDriverId() != null ? "Invited" : "Available",
                            driver == null ? null : driver.getPhone(), driver == null ? null : driver.getEmail(),
                            v.getMfgYear(), v.getMachineClass(), driver != null && Boolean.TRUE.equals(driver.getIsOnline()),
                            finished.size(), finished.stream().filter(j -> "PAID".equals(j.getPaymentStatus()))
                                .mapToDouble(j -> Objects.requireNonNullElse(j.getDriverAmount(),0.0)).sum(),
                            live == null ? null : live.getId(), live == null ? null : live.getDestinationAddressText(),
                            located ? driver.getLatitude() : null, located ? driver.getLongitude() : null);
    }

    private static Long operator(Vehicle v) {
        return v.getFleetOperatorId() != null ? v.getFleetOperatorId() : v.getInvitedDriverId();
    }

    private static boolean approved(Driver d) {
        return d.getUserId() != null && Set.of("ACTIVE","APPROVED","VERIFIED","OFFLINE","ONLINE","BUSY")
                .contains(String.valueOf(d.getStatus()));
    }

    private static void require(boolean ok, String error) {
        if (!ok) throw new IllegalArgumentException(error);
    }

    @Transactional
    public void change(Long userId, Long id, String action, String phone) {
        Driver me = drivers.findByUserId(userId).orElseThrow(() -> new IllegalArgumentException("Driver profile required"));
        Vehicle v = vehicles.findForUpdate(id).orElseThrow(() -> new IllegalArgumentException("Vehicle unavailable"));
        boolean owner = me.getId().equals(v.getDriverId()) && "FLEET_OWNER".equals(me.getSelectedRole());
        boolean invite = "invite-operator".equals(action);
        boolean accept = "accept-operator".equals(action);
        Driver recipient;
        String title;
        if (invite || accept) {
            require(invite ? owner && operator(v) == null : me.getId().equals(v.getInvitedDriverId()),
                    "This vehicle or invitation is unavailable");
            Driver manager = invite ? me : drivers.findById(v.getDriverId()).orElseThrow();
            require(approved(manager) && "FLEET_OWNER".equals(manager.getSelectedRole()) &&
                    ("APPROVED".equals(v.getStatus()) || "ACTIVE".equals(v.getStatus())), "Fleet and vehicle approval required");
            String number = phone == null ? "" : phone.trim().replaceFirst("^[+]91", "");
            boolean email = number.contains("@");
            if (invite) require(email ? number.matches("[^@ ]+@[^@ ]+[.][^@ ]+") : number.matches("[6-9][0-9]{9}"),
                    "Enter the registered phone or email");
            Driver driver = invite ? (email ? drivers.findByEmailIgnoreCase(number) :
                    drivers.findByPhone(number).or(() -> drivers.findByPhone("+91" + number)))
                    .orElseThrow(() -> new IllegalArgumentException("Ask the driver to register first")) : me;
            require(approved(driver) && !manager.getId().equals(driver.getId()) &&
                    "FLEET".equals(driver.getOperationType()) && !"FLEET_OWNER".equals(driver.getSelectedRole()),
                    "Choose an approved fleet driver");
            if (accept) drivers.lockById(driver.getId()).orElseThrow();
            require(!vehicles.existsByFleetOperatorId(driver.getId()), "Driver already has an assignment");
            require(v.getVehicleModelId() != null && v.getVehicleModelId().equals(driver.getVehicleModelId()) &&
                    Objects.equals(v.getVehicleSubModelId(),driver.getVehicleSubModelId()), "Driver must register for this model and variant");
            v.setInvitedDriverId(invite ? driver.getId() : null);
            if (accept) {
                var account = users.findById(driver.getUserId()).orElseThrow();
                var ownerAccount = users.findById(manager.getUserId()).orElseThrow();
                var contractor = contractors.findByUserId(manager.getUserId()).orElseGet(() ->
                    contractors.save(com.jcbbooking.model.Contractor.builder().userId(manager.getUserId())
                        .fullName(manager.getFullName()).phone(manager.getPhone()).email(manager.getEmail()).build()));
                Long company = contractor.getId();
                require((account.getContractorId() == null || company.equals(account.getContractorId()))
                    && (driver.getContractorId() == null || company.equals(driver.getContractorId()))
                    && (ownerAccount.getContractorId() == null || company.equals(ownerAccount.getContractorId())),
                    "An account is already linked to another fleet");
                ownerAccount.setContractorId(company);
                account.setContractorId(company);
                driver.setContractorId(company);
                v.setFleetOperatorId(driver.getId());
                v.setFleetAssignedAt(java.time.LocalDateTime.now());
            }
            recipient = invite ? driver : manager;
            title = invite ? "Fleet invitation" : "Vehicle assignment accepted";
        } else {
            require(operator(v) != null && (owner || me.getId().equals(operator(v))), "No matching assignment");
            require("release-operator".equals(action) || ("decline-operator".equals(action) &&
                    me.getId().equals(v.getInvitedDriverId())), "Invitation unavailable");
            Driver driver = drivers.findById(operator(v)).orElseThrow();
            if (v.getFleetOperatorId() != null) {
                require(!Boolean.TRUE.equals(driver.getIsOnline()) &&
                        bookings.findFirstByDriverIdAndStatusInOrderByCreatedAtDesc(driver.getId(),
                        List.of("ASSIGNED","ACCEPTED","DRIVER_ON_THE_WAY","ARRIVED","STARTED","IN_PROGRESS")).isEmpty(),
                        "Finish the current job and go offline first");
            }
            if (v.getFleetOperatorId() != null) {
                var manager = drivers.findById(v.getDriverId()).orElseThrow();
                contractors.findByUserId(manager.getUserId()).ifPresent(c -> {
                    if (c.getId().equals(driver.getContractorId())) driver.setContractorId(null);
                    users.findById(driver.getUserId()).filter(u -> c.getId().equals(u.getContractorId()))
                        .ifPresent(u -> u.setContractorId(null));
                });
            }
            recipient = owner ? driver : drivers.findById(v.getDriverId()).orElseThrow();
            title = v.getFleetOperatorId() != null ? "Assignment ended" : owner ? "Invitation cancelled" : "Invitation declined";
            v.setInvitedDriverId(null);
            v.setFleetOperatorId(null);
            v.setFleetAssignedAt(null);
        }
        vehicles.saveAndFlush(v);
        String message = title + " · " + v.getRegNumber();
        notifications.save(UserNotification.builder().userId(recipient.getUserId()).targetType("INDIVIDUAL_USER")
                .notificationType("SYSTEM").title(title).message(message).deepLink("/profile?tab=fleet").build());
        if (invite) TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                try {
                    socket.sendBookingEventToUser(recipient.getUserId(), "OPERATOR_INVITATION", Map.of("type","OPERATOR_INVITATION",
                        "message",message,"vehicleId",id,"regNumber",v.getRegNumber()));
                } catch (RuntimeException ex) {
                    log.warn("Fleet invitation saved but live delivery failed for vehicle {}", id, ex);
                }
                try {
                    push.sendNotificationToUser(recipient.getUserId(), "Fleet invitation", message, Map.of(
                        "type","OPERATOR_INVITATION", "vehicleId", id.toString(), "deepLink","/profile?tab=fleet"));
                } catch (RuntimeException ex) {
                    log.warn("Could not send fleet invitation push for vehicle {}", id);
                }
            }
        });
    }
}
