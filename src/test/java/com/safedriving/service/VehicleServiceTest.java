package com.safedriving.service;

import com.safedriving.entity.Assignment;
import com.safedriving.entity.Driver;
import com.safedriving.entity.Trip;
import com.safedriving.entity.Vehicle;
import com.safedriving.entity.enums.TripStatus;
import com.safedriving.entity.enums.VehicleStatus;
import com.safedriving.exception.BadRequestException;
import com.safedriving.repository.AssignmentRepository;
import com.safedriving.repository.DeviceRepository;
import com.safedriving.repository.DriverRepository;
import com.safedriving.repository.TripRepository;
import com.safedriving.repository.VehicleRepository;
import com.safedriving.repository.VehicleTypeRepository;
import com.safedriving.service.impl.VehicleServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VehicleServiceTest {

    @Mock
    private VehicleRepository vehicleRepository;

    @Mock
    private VehicleTypeRepository vehicleTypeRepository;

    @Mock
    private DriverRepository driverRepository;

    @Mock
    private DeviceRepository deviceRepository;

    @Mock
    private TripRepository tripRepository;

    @Mock
    private AssignmentRepository assignmentRepository;

    @InjectMocks
    private VehicleServiceImpl vehicleService;

    private Vehicle vehicle;
    private Driver driver;

    @BeforeEach
    void setUp() {
        vehicle = Vehicle.builder()
                .id("veh-1")
                .plateNumber("51A-123.45")
                .status(VehicleStatus.AVAILABLE)
                .isDeleted(false)
                .build();

        driver = Driver.builder()
                .id("driver-1")
                .vehicle(vehicle)
                .isActive(true)
                .isDeleted(false)
                .build();
    }

    @Test
    @DisplayName("deleteVehicle - Chặn xóa khi xe đang thực hiện chuyến đi IN_PROGRESS")
    void deleteVehicle_BlocksWhenTripInProgress() {
        Trip inProgressTrip = Trip.builder()
                .id("trip-1")
                .vehicle(vehicle)
                .status(TripStatus.IN_PROGRESS)
                .isDeleted(false)
                .build();

        when(vehicleRepository.findByIdAndIsDeletedFalse("veh-1")).thenReturn(Optional.of(vehicle));
        when(tripRepository.findByVehicleIdAndIsDeletedFalseOrderByStartTimeDesc("veh-1"))
                .thenReturn(List.of(inProgressTrip));

        assertThrows(BadRequestException.class, () -> vehicleService.deleteVehicle("veh-1"));
        verify(vehicleRepository, never()).save(any());
        assertEquals(vehicle, driver.getVehicle());
    }

    @Test
    @DisplayName("deleteVehicle - Chặn xóa khi xe đang có chuyến đi ở trạng thái ASSIGNED")
    void deleteVehicle_BlocksWhenTripAssigned() {
        Trip assignedTrip = Trip.builder()
                .id("trip-2")
                .vehicle(vehicle)
                .status(TripStatus.ASSIGNED)
                .isDeleted(false)
                .build();

        when(vehicleRepository.findByIdAndIsDeletedFalse("veh-1")).thenReturn(Optional.of(vehicle));
        when(tripRepository.findByVehicleIdAndIsDeletedFalseOrderByStartTimeDesc("veh-1"))
                .thenReturn(List.of(assignedTrip));

        assertThrows(BadRequestException.class, () -> vehicleService.deleteVehicle("veh-1"));
        verify(vehicleRepository, never()).save(any());
    }

    @Test
    @DisplayName("deleteVehicle - Chặn xóa khi tài xế giữ xe có phân công chuyến đi chưa hoàn thành")
    void deleteVehicle_BlocksWhenDriverHasActiveAssignment() {
        Trip plannedTripWithAssignment = Trip.builder()
                .id("trip-3")
                .vehicle(null)
                .status(TripStatus.PLANNED)
                .isDeleted(false)
                .build();
        Assignment activeAssignment = Assignment.builder()
                .id("assign-1")
                .driver(driver)
                .trip(plannedTripWithAssignment)
                .isDeleted(false)
                .build();

        when(vehicleRepository.findByIdAndIsDeletedFalse("veh-1")).thenReturn(Optional.of(vehicle));
        when(tripRepository.findByVehicleIdAndIsDeletedFalseOrderByStartTimeDesc("veh-1"))
                .thenReturn(List.of());
        when(driverRepository.findAllByVehicleId("veh-1")).thenReturn(List.of(driver));
        when(assignmentRepository.findByDriverIdAndIsDeletedFalse("driver-1"))
                .thenReturn(List.of(activeAssignment));

        assertThrows(BadRequestException.class, () -> vehicleService.deleteVehicle("veh-1"));
        verify(vehicleRepository, never()).save(any());
    }

    @Test
    @DisplayName("deleteVehicle - Xóa mềm thành công, gỡ xe khỏi tài xế và chuyến chưa phân công, giữ nguyên lịch sử COMPLETED")
    void deleteVehicle_Success_UnlinksDriversAndUnassignedTrips() {
        Trip plannedTrip = Trip.builder()
                .id("trip-planned")
                .vehicle(vehicle)
                .status(TripStatus.PLANNED)
                .isDeleted(false)
                .build();
        Trip completedTrip = Trip.builder()
                .id("trip-completed")
                .vehicle(vehicle)
                .status(TripStatus.COMPLETED)
                .isDeleted(false)
                .build();
        Assignment completedAssignment = Assignment.builder()
                .id("assign-completed")
                .driver(driver)
                .trip(completedTrip)
                .isDeleted(false)
                .build();

        when(vehicleRepository.findByIdAndIsDeletedFalse("veh-1")).thenReturn(Optional.of(vehicle));
        when(tripRepository.findByVehicleIdAndIsDeletedFalseOrderByStartTimeDesc("veh-1"))
                .thenReturn(List.of(plannedTrip, completedTrip));
        when(driverRepository.findAllByVehicleId("veh-1")).thenReturn(List.of(driver));
        when(assignmentRepository.findByDriverIdAndIsDeletedFalse("driver-1"))
                .thenReturn(List.of(completedAssignment));

        vehicleService.deleteVehicle("veh-1");

        assertTrue(vehicle.getIsDeleted());
        assertNull(driver.getVehicle());
        assertNull(plannedTrip.getVehicle());
        assertNotNull(completedTrip.getVehicle());
        verify(tripRepository).saveAll(List.of(plannedTrip));
        verify(driverRepository).saveAll(List.of(driver));
        verify(vehicleRepository).save(vehicle);
    }
}
