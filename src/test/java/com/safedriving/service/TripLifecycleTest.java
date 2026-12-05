package com.safedriving.service;

import com.safedriving.dto.request.TripRequest;
import com.safedriving.dto.response.AssignmentResponse;
import com.safedriving.dto.response.TripResponse;
import com.safedriving.entity.AlcoholRecord;
import com.safedriving.entity.Assignment;
import com.safedriving.entity.Driver;
import com.safedriving.entity.Staff;
import com.safedriving.entity.Trip;
import com.safedriving.entity.Vehicle;
import com.safedriving.entity.VehicleType;
import com.safedriving.entity.enums.TripStatus;
import com.safedriving.entity.enums.VehicleStatus;
import com.safedriving.exception.BadRequestException;
import com.safedriving.repository.AlcoholRecordRepository;
import com.safedriving.repository.AssignmentRepository;
import com.safedriving.repository.DriverRepository;
import com.safedriving.repository.StaffRepository;
import com.safedriving.repository.TripRepository;
import com.safedriving.repository.VehicleRepository;
import com.safedriving.repository.VehicleTypeRepository;
import com.safedriving.service.impl.AssignmentServiceImpl;
import com.safedriving.service.impl.TripServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@DataJpaTest(showSql = false)
@Import({TripServiceImpl.class, AssignmentServiceImpl.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class TripLifecycleTest {

    @Autowired
    private TripService tripService;
    @Autowired
    private TripRepository tripRepository;
    @Autowired
    private VehicleRepository vehicleRepository;
    @Autowired
    private VehicleTypeRepository vehicleTypeRepository;
    @Autowired
    private AssignmentService assignmentService;
    @Autowired
    private AssignmentRepository assignmentRepository;
    @Autowired
    private StaffRepository staffRepository;
    @Autowired
    private DriverRepository driverRepository;
    @Autowired
    private AlcoholRecordRepository alcoholRecordRepository;

    @Test
    void createTripChecksDepartureAgainstTheCurrentMinute() {
        ZoneId zone = ZoneId.of("Asia/Ho_Chi_Minh");
        LocalDateTime currentMinute = LocalDateTime.now(zone).truncatedTo(ChronoUnit.MINUTES);
        TripRequest request = TripRequest.builder().startLocation("A").endLocation("B")
                .plannedStartTime(currentMinute.minusSeconds(1)).build();
        assertThrows(BadRequestException.class, () -> tripService.createTrip(request));

        LocalDateTime tomorrow = currentMinute.plusDays(1);
        request.setPlannedStartTime(tomorrow);
        assertThat(tripService.createTrip(request).getPlannedStartTime()).isEqualTo(tomorrow);
    }

    @Test
    void scheduleUsesDepartureDateAndKeepsOvernightTripsVisible() {
        LocalDate today = LocalDate.of(2026, 12, 4);
        LocalDate tomorrow = today.plusDays(1);
        Driver driver = createDriver("0900000004");
        Trip upcoming = tripRepository.save(Trip.builder().driver(driver).status(TripStatus.ASSIGNED)
                .plannedStartTime(tomorrow.atStartOfDay()).build());
        assignmentRepository.save(Assignment.builder().driver(driver).trip(upcoming)
                .assignmentAt(today.atTime(9, 0)).build());
        Trip overnight = tripRepository.save(Trip.builder().driver(driver).status(TripStatus.IN_PROGRESS)
                .startTime(today.minusDays(1).atTime(23, 0)).build());
        assignmentRepository.save(Assignment.builder().driver(driver).trip(overnight)
                .assignmentAt(today.minusDays(1).atTime(10, 0)).build());

        assertThat(assignmentService.getTodayByDriverId(driver.getId(), today))
                .extracting(AssignmentResponse::getTripId).containsExactly(overnight.getId());
        tripService.endTrip(overnight.getId(), null);
        assertThat(assignmentService.getTodayByDriverId(driver.getId(), tomorrow))
                .extracting(AssignmentResponse::getTripId).containsExactly(upcoming.getId());
    }

    @Test
    void repeatedStartKeepsTheOriginalStartTimeForPlannedTrips() {
        String tripId = tripRepository.save(Trip.builder().status(TripStatus.PLANNED).build()).getId();

        TripResponse started = tripService.startTrip(tripId);
        TripResponse retried = tripService.startTrip(tripId);

        assertThat(started.getStatus()).isEqualTo(TripStatus.IN_PROGRESS);
        assertThat(started.getStartTime()).isNotNull();
        assertThat(retried.getStartTime()).isEqualTo(started.getStartTime());
    }

    @Test
    void concurrentEndRequestsOnlyUpdateTheOdometerOnce() throws Exception {
        Vehicle vehicle = createVehicleInService("TEST-01");
        String tripId = tripRepository.save(Trip.builder()
                .status(TripStatus.IN_PROGRESS).vehicle(vehicle).distanceKm(20.0).build()).getId();

        CyclicBarrier ready = new CyclicBarrier(2);
        Callable<TripResponse> endTrip = () -> {
            ready.await(10, TimeUnit.SECONDS);
            return tripService.endTrip(tripId, null);
        };

        try (var executor = Executors.newFixedThreadPool(2)) {
            var firstRequest = executor.submit(endTrip);
            var secondRequest = executor.submit(endTrip);
            TripResponse first = firstRequest.get(10, TimeUnit.SECONDS);
            TripResponse second = secondRequest.get(10, TimeUnit.SECONDS);

            assertThat(first.getStatus()).isEqualTo(TripStatus.COMPLETED);
            assertThat(second.getStatus()).isEqualTo(TripStatus.COMPLETED);
            assertThat(first.getEndTime()).isNotNull();
            assertThat(second.getEndTime()).isEqualTo(first.getEndTime());
        }

        TripResponse retry = tripService.endTrip(tripId, 99.0);
        assertThat(retry.getDistanceKm()).isEqualTo(20.0);
        assertThrows(BadRequestException.class, () -> tripService.startTrip(tripId));

        Vehicle updatedVehicle = vehicleRepository.findById(vehicle.getId()).orElseThrow();
        assertThat(updatedVehicle.getStatus()).isEqualTo(VehicleStatus.AVAILABLE);
        assertThat(updatedVehicle.getOdometerKm()).isEqualTo(120.0);
    }

    @Test
    void runningTripCannotBeDeletedAndCanBeDeletedAfterCompletion() {
        Vehicle vehicle = createVehicleInService("TEST-02");
        Driver driver = createDriver("0900000001");
        Trip trip = tripRepository.save(Trip.builder().status(TripStatus.IN_PROGRESS)
                .vehicle(vehicle).driver(driver).build());
        Assignment assignment = assignmentRepository.save(Assignment.builder().trip(trip).driver(driver).build());

        assertThrows(BadRequestException.class, () -> tripService.deleteTrip(trip.getId()));
        assertThat(tripRepository.findByIdAndIsDeletedFalse(trip.getId())).isPresent();
        assertThat(assignmentRepository.findByIdAndIsDeletedFalse(assignment.getId())).isPresent();
        assertThat(vehicleRepository.findById(vehicle.getId()).orElseThrow().getStatus())
                .isEqualTo(VehicleStatus.IN_SERVICE);

        tripService.endTrip(trip.getId(), null);
        tripService.deleteTrip(trip.getId());

        assertThat(tripRepository.findByIdAndIsDeletedFalse(trip.getId())).isEmpty();
        assertThat(assignmentRepository.findByIdAndIsDeletedFalse(assignment.getId())).isEmpty();
        assertThat(vehicleRepository.findById(vehicle.getId()).orElseThrow().getStatus())
                .isEqualTo(VehicleStatus.AVAILABLE);
    }

    @Test
    void resumingRequiresAPassingResultForTheAssignedDriver() {
        Driver driver = createDriver("0900000002");
        Driver otherDriver = createDriver("0900000003");
        Trip trip = tripRepository.save(Trip.builder().status(TripStatus.IN_PROGRESS).driver(driver).build());
        assignmentRepository.save(Assignment.builder().trip(trip).driver(driver).build());

        alcoholRecordRepository.save(AlcoholRecord.builder()
                .trip(trip).driver(otherDriver).alcoholLevel(BigDecimal.ZERO).build());
        assertThat(assignmentService.getTodayByDriverId(driver.getId(), LocalDate.now()))
                .extracting(AssignmentResponse::isCanResumeWithoutVerification).containsExactly(false);

        alcoholRecordRepository.save(AlcoholRecord.builder()
                .trip(trip).driver(driver).alcoholLevel(BigDecimal.ZERO).build());
        assertThat(assignmentService.getTodayByDriverId(driver.getId(), LocalDate.now()))
                .extracting(AssignmentResponse::isCanResumeWithoutVerification).containsExactly(true);

        alcoholRecordRepository.save(AlcoholRecord.builder()
                .trip(trip).driver(driver).alcoholLevel(BigDecimal.ONE).build());
        assertThat(assignmentService.getTodayByDriverId(driver.getId(), LocalDate.now()))
                .extracting(AssignmentResponse::isCanResumeWithoutVerification).containsExactly(false);
    }

    private Vehicle createVehicleInService(String plateNumber) {
        VehicleType vehicleType = vehicleTypeRepository.findById((short) 1)
                .orElseGet(() -> vehicleTypeRepository.save(VehicleType.builder()
                        .id((short) 1).code("BUS").name("Bus").build()));
        return vehicleRepository.save(Vehicle.builder()
                .plateNumber(plateNumber).vehicleType(vehicleType)
                .status(VehicleStatus.IN_SERVICE).odometerKm(100.0).build());
    }

    private Driver createDriver(String phone) {
        Staff staff = staffRepository.save(Staff.builder().firstName("Test").lastName("Driver")
                .dateOfBirth(LocalDate.of(1990, 1, 1)).phone(phone).build());
        return driverRepository.save(Driver.builder().hireDate(LocalDate.now()).staff(staff).build());
    }
}
