package com.safedriving.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safedriving.entity.AccidentBlackspot;
import com.safedriving.entity.Driver;
import com.safedriving.entity.SafetyAlertLog;
import com.safedriving.entity.ShiftSession;
import com.safedriving.entity.Vehicle;
import com.safedriving.entity.enums.IncidentSeverity;
import com.safedriving.entity.enums.SafetyAlertType;
import com.safedriving.entity.enums.ShiftStatus;
import com.safedriving.repository.AccidentBlackspotRepository;
import com.safedriving.repository.DriverRepository;
import com.safedriving.repository.SafetyAlertLogRepository;
import com.safedriving.repository.ShiftSessionRepository;
import com.safedriving.repository.VehicleRepository;
import com.safedriving.service.GeofenceService;
import com.safedriving.service.MqttPublisherService;
import com.safedriving.service.SseBroadcasterService;
import com.safedriving.util.HaversineUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
@RequiredArgsConstructor
public class GeofenceServiceImpl implements GeofenceService {

    private final AccidentBlackspotRepository accidentBlackspotRepository;
    private final SafetyAlertLogRepository safetyAlertLogRepository;
    private final VehicleRepository vehicleRepository;
    private final DriverRepository driverRepository;
    private final ShiftSessionRepository shiftSessionRepository;
    private final SseBroadcasterService sseBroadcasterService;
    private final MqttPublisherService mqttPublisherService;
    private final ObjectMapper objectMapper;

    // Cooldown 15 giây cho mỗi cặp (vehicleId, blackspotId) để tránh spam liên tục
    // nhưng vẫn phản hồi nhanh khi demo
    private final Map<String, Long> alertCooldownMap = new ConcurrentHashMap<>();
    private static final long COOLDOWN_MS = 15_000L;

    // Lọc theo hướng đi: chỉ cảnh báo khi xe đang lao vào LÕI vùng nguy hiểm,
    // không cảnh báo khi xe chỉ đi sượt mép vòng tròn (vd đường song song cách điểm đen 150 m).
    // Lõi = CORE_RATIO x bán kính (bán kính 200 m -> lõi 100 m).
    private static final double CORE_RATIO = 0.5;
    // Xe phải dịch chuyển ít nhất chừng này mới suy ra được hướng đi (tránh nhiễu GPS khi đứng yên).
    private static final double MIN_MOVE_METERS = 2.0;
    private static final double METERS_PER_DEG_LAT = 111_320.0;
    // Vị trí trước đó của từng xe (lat, lng), dùng cùng vị trí hiện tại để suy ra hướng đi.
    private final Map<String, double[]> lastPositionMap = new ConcurrentHashMap<>();

    @Override
    public List<AccidentBlackspot> getActiveBlackspots() {
        return accidentBlackspotRepository.findByIsActiveTrueAndIsDeletedFalse();
    }

    @Override
    @Transactional
    public void checkBlackspotGeofence(String vehicleId, double currentLat, double currentLng, Double speedKmh) {
        if (vehicleId == null || vehicleId.isBlank()) {
            return;
        }

        // Cần 2 vị trí liên tiếp để biết xe đang đi về hướng nào.
        double[] prev = lastPositionMap.get(vehicleId);
        if (prev == null) {
            lastPositionMap.put(vehicleId, new double[]{currentLat, currentLng});
            return;
        }
        double moved = HaversineUtil.calculateDistanceMeters(prev[0], prev[1], currentLat, currentLng);
        if (moved < MIN_MOVE_METERS) {
            return; // gần như đứng yên: giữ vị trí cũ làm mốc, chưa suy ra được hướng
        }
        lastPositionMap.put(vehicleId, new double[]{currentLat, currentLng});

        List<AccidentBlackspot> blackspots = getActiveBlackspots();
        if (blackspots.isEmpty()) {
            return;
        }

        long now = System.currentTimeMillis();

        for (AccidentBlackspot spot : blackspots) {
            double distanceMeters = HaversineUtil.calculateDistanceMeters(
                    currentLat, currentLng,
                    spot.getLatitude(), spot.getLongitude());

            double radius = spot.getRadiusMeters() != null ? spot.getRadiusMeters() : 200.0;

            if (distanceMeters <= radius
                    && isHeadingIntoCore(prev, currentLat, currentLng, spot, distanceMeters, radius * CORE_RATIO)) {
                String cooldownKey = vehicleId + "_" + spot.getId();
                // compute() chạy nguyên tử trên từng khoá: hai luồng cùng kiểm tra một cặp (xe, điểm đen)
                // thì chỉ một luồng được ghi thời điểm mới và phát cảnh báo.
                boolean[] shouldAlert = {false};
                alertCooldownMap.compute(cooldownKey, (k, last) -> {
                    if (last == null || (now - last) > COOLDOWN_MS) {
                        shouldAlert[0] = true;
                        return now;
                    }
                    return last;
                });
                if (shouldAlert[0]) {
                    triggerBlackspotAlert(vehicleId, spot, distanceMeters, currentLat, currentLng, speedKmh);
                }
            }
        }
    }

    /**
     * Xe có đang lao vào lõi điểm đen không?
     * Đổi toạ độ ra mét trên mặt phẳng tại chỗ xe (đủ chính xác trong vài trăm mét), lấy hướng đi
     * = vị trí trước -> vị trí hiện tại, rồi tính: nếu cứ đi thẳng như vậy thì xe sẽ đi qua cách
     * tâm điểm đen bao xa (khoảng cách vuông góc từ tâm tới đường đi).
     * - Đã ở trong lõi: cảnh báo.
     * - Tâm nằm phía sau (xe đang đi ra xa): không cảnh báo.
     * - Tâm phía trước và đường đi cắt qua lõi: cảnh báo; chỉ sượt mép: không cảnh báo.
     */
    private boolean isHeadingIntoCore(double[] prev, double lat, double lng,
                                      AccidentBlackspot spot, double distanceMeters, double coreMeters) {
        if (distanceMeters <= coreMeters) {
            return true;
        }
        double metersPerDegLng = METERS_PER_DEG_LAT * Math.cos(Math.toRadians(lat));
        // Vector hướng đi (mét)
        double dx = (lng - prev[1]) * metersPerDegLng;
        double dy = (lat - prev[0]) * METERS_PER_DEG_LAT;
        // Vector từ xe tới tâm điểm đen (mét)
        double cx = (spot.getLongitude() - lng) * metersPerDegLng;
        double cy = (spot.getLatitude() - lat) * METERS_PER_DEG_LAT;

        double moveLen = Math.hypot(dx, dy);
        if (moveLen == 0) {
            return false;
        }
        double ahead = (cx * dx + cy * dy) / moveLen; // > 0: tâm nằm phía trước xe
        if (ahead <= 0) {
            return false;
        }
        double missDistance = Math.abs(cx * dy - cy * dx) / moveLen; // xe sẽ đi qua cách tâm bao xa
        return missDistance <= coreMeters;
    }

    private void triggerBlackspotAlert(String vehicleId, AccidentBlackspot spot, double distanceMeters,
            double currentLat, double currentLng, Double speedKmh) {
        log.warn("🚨 [GEOFENCE TRIGGER] Xe {} đã tiến vào vùng nguy hiểm: {} (Khoảng cách: {}m <= Bán kính: {}m)",
                vehicleId, spot.getName(), Math.round(distanceMeters), Math.round(spot.getRadiusMeters()));

        // Tìm thông tin xe và ca lái
        Optional<Vehicle> vehicleOpt = vehicleRepository.findByIdAndIsDeletedFalse(vehicleId);
        if (vehicleOpt.isEmpty()) {
            vehicleOpt = vehicleRepository.findByPlateNumberAndIsDeletedFalse(vehicleId);
        }
        Vehicle vehicle = vehicleOpt.orElse(null);

        Driver driver = null;
        ShiftSession shift = null;

        if (vehicle != null) {
            Optional<ShiftSession> shiftOpt = shiftSessionRepository.findByVehicleIdAndStatus(
                    vehicle.getId(), ShiftStatus.ACTIVE);
            if (shiftOpt.isPresent()) {
                shift = shiftOpt.get();
                driver = shift.getDriver();
            } else {
                Optional<Driver> driverOpt = driverRepository.findByVehicleIdAndIsDeletedFalse(vehicle.getId());
                driver = driverOpt.orElse(null);
            }
        }

        // 1. Lưu bản ghi SafetyAlertLog loại BLACKSPOT_WARNING
        if (vehicle != null) {
            SafetyAlertLog alertLog = SafetyAlertLog.builder()
                    .shift(shift)
                    .vehicle(vehicle)
                    .driver(driver)
                    .alertType(SafetyAlertType.BLACKSPOT_WARNING)
                    .severity(IncidentSeverity.HIGH)
                    .timestamp(LocalDateTime.now())
                    .latitude(currentLat)
                    .longitude(currentLng)
                    .speedKmh(speedKmh)
                    .isSynced(true)
                    .build();
            safetyAlertLogRepository.save(alertLog);
        }

        // 2. Tạo Payload cảnh báo chuẩn
        Map<String, Object> alertPayload = new HashMap<>();
        alertPayload.put("event", "BLACKSPOT_WARNING");
        alertPayload.put("vehicle_id", vehicle != null ? vehicle.getId() : vehicleId);
        alertPayload.put("plate_number", vehicle != null ? vehicle.getPlateNumber() : vehicleId);
        alertPayload.put("driver_name", driver != null && driver.getStaff() != null
                ? driver.getStaff().getLastName() + " " + driver.getStaff().getFirstName()
                : "Tài xế");
        alertPayload.put("blackspot_id", spot.getId());
        alertPayload.put("blackspot_name", spot.getName());
        alertPayload.put("hazard_type", spot.getHazardType().name());
        alertPayload.put("distance_meters", Math.round(distanceMeters));
        alertPayload.put("radius_meters", spot.getRadiusMeters());
        alertPayload.put("latitude", currentLat);
        alertPayload.put("longitude", currentLng);
        alertPayload.put("speed_kmh", speedKmh);
        alertPayload.put("description", spot.getDescription());
        alertPayload.put("feedback_count", spot.getFeedbackCount());
        alertPayload.put("message",
                String.format("CẢNH BÁO: Sắp tới điểm đen tai nạn '%s' (cách %dm)! Chú ý giảm tốc độ.",
                        spot.getName(), Math.round(distanceMeters)));
        alertPayload.put("timestamp", System.currentTimeMillis());

        try {
            String jsonPayload = objectMapper.writeValueAsString(alertPayload);

            // 3. Bắn SSE Realtime xuống Web Dashboard
            sseBroadcasterService.broadcast("alert", alertPayload);

            // 4. Bắn MQTT xuống đúng điện thoại của xe đó (App chỉ nghe topic riêng của xe mình).
            // Xe gửi GPS bằng biển số thay vì id thì phát thêm lên topic theo đúng chuỗi xe đã dùng.
            String resolvedVehicleId = vehicle != null ? vehicle.getId() : vehicleId;
            String targetTopic = String.format("driverguard/warnings/%s", resolvedVehicleId);
            mqttPublisherService.publish(targetTopic, jsonPayload);
            if (!resolvedVehicleId.equals(vehicleId)) {
                mqttPublisherService.publish(String.format("driverguard/warnings/%s", vehicleId), jsonPayload);
            }

            log.info("📢 Đã phát cảnh báo Geofence thành công tới SSE và MQTT topic [{}]", targetTopic);

        } catch (Exception e) {
            log.error("❌ Lỗi khi đóng gói JSON cảnh báo geofence: {}", e.getMessage(), e);
        }
    }
}
