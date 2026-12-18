package com.safedriving.repository;

import com.safedriving.entity.AlcoholRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface AlcoholRecordRepository extends JpaRepository<AlcoholRecord, Long> {

    List<AlcoholRecord> findByDriverIdOrderByMeasurementTimeDesc(String driverId);
    Optional<AlcoholRecord> findFirstByTripIdAndDriverIdOrderByIdDesc(String tripId, String driverId);
}
