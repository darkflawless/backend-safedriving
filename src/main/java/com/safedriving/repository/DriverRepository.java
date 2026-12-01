package com.safedriving.repository;

import com.safedriving.entity.Driver;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.List;
import java.util.Optional;

@Repository
public interface DriverRepository extends JpaRepository<Driver, String> {

    Optional<Driver> findByIdAndIsDeletedFalse(String id);

    List<Driver> findByIsDeletedFalse();

    boolean existsByStaffId(String staffId);

    boolean existsByStaffIdAndIsDeletedFalse(String staffId);

    boolean existsByStaffIdAndIdNot(String staffId, String id);

    Optional<Driver> findByStaffId(String staffId);

    Optional<Driver> findByStaffAccountIdAndIsDeletedFalse(String accountId);

    Optional<Driver> findByVehicleIdAndIsDeletedFalse(String vehicleId);

    List<Driver> findAllByVehicleId(String vehicleId);
}


