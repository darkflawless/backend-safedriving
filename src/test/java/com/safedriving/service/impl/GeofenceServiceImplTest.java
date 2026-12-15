package com.safedriving.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safedriving.entity.AccidentBlackspot;
import com.safedriving.repository.AccidentBlackspotRepository;
import com.safedriving.repository.DriverRepository;
import com.safedriving.repository.SafetyAlertLogRepository;
import com.safedriving.repository.ShiftSessionRepository;
import com.safedriving.repository.VehicleRepository;
import com.safedriving.service.MqttPublisherService;
import com.safedriving.service.SseBroadcasterService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Geofence chỉ cảnh báo khi xe lao vào lõi điểm đen, không cảnh báo khi chỉ đi sượt mép.
 * Điểm đen đặt tại (21.03, 105.79), bán kính 200 m, lõi 100 m. Xe đi theo hướng tây -> đông.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class GeofenceServiceImplTest {

    private static final double LAT = 21.03;
    private static final double LNG = 105.79;
    private static final double M_LAT = 1 / 111_320.0;
    private static final double M_LNG = 1 / (111_320.0 * Math.cos(Math.toRadians(LAT)));

    @Mock AccidentBlackspotRepository accidentBlackspotRepository;
    @Mock SafetyAlertLogRepository safetyAlertLogRepository;
    @Mock VehicleRepository vehicleRepository;
    @Mock DriverRepository driverRepository;
    @Mock ShiftSessionRepository shiftSessionRepository;
    @Mock SseBroadcasterService sseBroadcasterService;
    @Mock MqttPublisherService mqttPublisherService;
    GeofenceServiceImpl geofence;

    @BeforeEach
    void setUp() {
        geofence = new GeofenceServiceImpl(accidentBlackspotRepository, safetyAlertLogRepository, vehicleRepository,
                driverRepository, shiftSessionRepository, sseBroadcasterService, mqttPublisherService, new ObjectMapper());
        AccidentBlackspot spot = AccidentBlackspot.builder()
                .name("Nga tu thu").latitude(LAT).longitude(LNG).radiusMeters(200.0).build();
        spot.setId("spot-1");
        when(accidentBlackspotRepository.findByIsActiveTrueAndIsDeletedFalse()).thenReturn(List.of(spot));
    }

    /** Gửi một vị trí cách tâm (đông x mét, bắc y mét). */
    private void at(String xe, double eastMeters, double northMeters) {
        geofence.checkBlackspotGeofence(xe, LAT + northMeters * M_LAT, LNG + eastMeters * M_LNG, 40.0);
    }

    @Test
    void diThangQuaTam_canhBao() {
        at("xe-A", -180, 0);
        at("xe-A", -130, 0); // trong vùng 200 m, đang hướng thẳng vào tâm
        verify(mqttPublisherService, times(1)).publish(eq("driverguard/warnings/xe-A"), anyString());
    }

    @Test
    void duongSongSongCach150m_khongCanhBao() {
        at("xe-B", -200, 150);
        at("xe-B", -100, 150); // cách tâm ~180 m (trong vòng tròn) nhưng chỉ sượt qua cách tâm 150 m
        at("xe-B", 0, 150);    // điểm gần tâm nhất: 150 m, vẫn ngoài lõi
        at("xe-B", 100, 150);
        verify(mqttPublisherService, never()).publish(anyString(), anyString());
        verify(sseBroadcasterService, never()).broadcast(anyString(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void cheoQuaLoi_canhBao() {
        at("xe-C", -180, 60);
        at("xe-C", -130, 60); // sẽ đi qua cách tâm 60 m (< lõi 100 m)
        verify(mqttPublisherService, times(1)).publish(anyString(), anyString());
    }

    @Test
    void dangDiRaXa_khongCanhBao() {
        at("xe-D", 120, 0);
        at("xe-D", 170, 0); // trong vùng nhưng tâm ở phía sau
        verify(mqttPublisherService, never()).publish(anyString(), anyString());
    }

    @Test
    void diemDauTien_chuaBietHuong_khongCanhBao() {
        at("xe-E", -50, 0);
        verify(mqttPublisherService, never()).publish(anyString(), anyString());
    }

    @Test
    void daOTrongLoi_canhBao() {
        at("xe-F", 40, 0);
        at("xe-F", 70, 0); // đang đi ra nhưng còn trong lõi 100 m
        verify(mqttPublisherService, times(1)).publish(anyString(), anyString());
    }

    @Test
    void dungYen_khongSuyRaHuong() {
        at("xe-G", -150, 0);
        at("xe-G", -149.5, 0); // nhích 0.5 m (nhiễu GPS)
        verify(mqttPublisherService, never()).publish(anyString(), anyString());
        at("xe-G", -120, 0);   // so với mốc cũ -150 m: đi vào tâm
        verify(mqttPublisherService, times(1)).publish(anyString(), anyString());
    }
}
