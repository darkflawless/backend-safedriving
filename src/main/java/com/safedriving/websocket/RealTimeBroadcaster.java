package com.safedriving.websocket;

import org.springframework.stereotype.Service;

/**
 * Lớp đóng gói payload JSON chuẩn và gọi RealTimeHandler phát tới Web.
 * Hiện chỉ dùng cho cảnh báo nồng độ cồn (IoT); GPS và vi phạm AI đi qua SSE.
 *
 * @author phanthuy0811
 */
@Service
public class RealTimeBroadcaster {

    private final RealTimeHandler realTimeHandler;

    public RealTimeBroadcaster(RealTimeHandler realTimeHandler) {
        this.realTimeHandler = realTimeHandler;
    }

    /** Gửi cảnh báo tài xế vi phạm nồng độ cồn trước chuyến đi */
    public void sendAlcoholViolationAlert(String tripId, String driverId, String driverName, java.math.BigDecimal alcoholLevel) {
        String json = String.format(
                "{\"type\":\"ALCOHOL_VIOLATION_ALERT\",\"tripId\":\"%s\",\"driverId\":\"%s\",\"driverName\":\"%s\",\"alcoholLevel\":%s,\"message\":\"CẢNH BÁO: Tài xế %s vi phạm nồng độ cồn (%s mg/L). Chuyến đi %s đã chuyển sang trạng thái REASSIGN_REQUIRED và gỡ bỏ tài xế.\"}",
                tripId != null ? tripId : "",
                driverId != null ? driverId : "",
                driverName != null ? driverName : "",
                alcoholLevel != null ? alcoholLevel.toPlainString() : "0.0",
                driverName != null ? driverName : "N/A",
                alcoholLevel != null ? alcoholLevel.toPlainString() : "0.0",
                tripId != null ? tripId : "");
        realTimeHandler.broadcastToWeb(json);
    }
}
