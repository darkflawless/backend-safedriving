package com.safedriving.repository;

import com.safedriving.entity.Trip;
import com.safedriving.entity.enums.TripStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface TripRepository extends JpaRepository<Trip, String> {
    List<Trip> findAllByIsDeletedFalse();
    Optional<Trip> findByIdAndIsDeletedFalse(String id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Trip t where t.id = :id and t.isDeleted = false")
    Optional<Trip> findByIdForUpdate(@Param("id") String id);

    List<Trip> findAllByIsDeletedFalseOrderByStartTimeDesc();

    List<Trip> findByStatusAndIsDeletedFalseOrderByStartTimeDesc(TripStatus status);

    List<Trip> findByDriverIdAndIsDeletedFalseOrderByStartTimeDesc(String driverId);

    List<Trip> findByVehicleIdAndIsDeletedFalseOrderByStartTimeDesc(String vehicleId);

    Optional<Trip> findFirstByDriverIdAndStatusAndIsDeletedFalseOrderByStartTimeDesc(String driverId, TripStatus status);

    Optional<Trip> findFirstByVehicleIdAndStatusAndIsDeletedFalseOrderByStartTimeDesc(String vehicleId, TripStatus status);
}
