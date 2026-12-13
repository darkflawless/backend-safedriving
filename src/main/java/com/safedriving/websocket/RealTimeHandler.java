package com.safedriving.websocket;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/**
 * Quản lý kết nối WebSocket của Web Admin và phát cảnh báo (nồng độ cồn) tới các Web đang mở.
 *
 * @author phanthuy0811
 */
@Component
public class RealTimeHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(RealTimeHandler.class);

    private final SessionRegistry registry;

    public RealTimeHandler(SessionRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        registry.registerWebSession(session);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        registry.removeWebSession(session.getId());
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.error("[WebSocket] Lỗi transport {}: {}", session.getId(), exception.getMessage());
    }

    /**
     * Gửi cảnh báo đến TẤT CẢ Web Admin đang kết nối
     */
    public void broadcastToWeb(String jsonMessage) {
        for (WebSocketSession session : registry.getAllWebSessions()) {
            try {
                if (session.isOpen()) {
                    session.sendMessage(new TextMessage(jsonMessage));
                }
            } catch (Exception e) {
                log.error("[WebSocket] Lỗi gửi đến web session {}: {}", session.getId(), e.getMessage());
            }
        }
    }
}
