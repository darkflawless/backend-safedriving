package com.safedriving.websocket;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketSession;

import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Quản lý các kết nối WebSocket đang mở của Web Admin.
 *
 * @author phanthuy0811
 */
@Component
public class SessionRegistry {

    private static final Logger log = LoggerFactory.getLogger(SessionRegistry.class);

    // Lưu các session từ Web Admin: sessionId -> WebSocketSession
    private final Map<String, WebSocketSession> webSessions = new ConcurrentHashMap<>();

    public void registerWebSession(WebSocketSession session) {
        webSessions.put(session.getId(), session);
        log.info("🌐 [WebSocket] Web Admin đã kết nối: {}", session.getId());
    }

    public void removeWebSession(String sessionId) {
        webSessions.remove(sessionId);
        log.info("🌐 [WebSocket] Web Admin đã ngắt kết nối: {}", sessionId);
    }

    public Collection<WebSocketSession> getAllWebSessions() {
        return webSessions.values();
    }
}
