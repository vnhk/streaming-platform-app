package com.bervan.streamingapp;


import com.bervan.logging.JsonLogger;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.*;

import java.io.EOFException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class RemoteControlWebSocketHandler implements WebSocketHandler {
    private final JsonLogger log = JsonLogger.getLogger(getClass(), "streaming");

    private final Map<String, WebSocketSession> tvSessions = new ConcurrentHashMap<>();
    private final Map<String, WebSocketSession> remoteSessions = new ConcurrentHashMap<>();

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        String deviceType = (String) session.getAttributes().get("deviceType");
        String roomId = (String) session.getAttributes().get("roomId");
        String sessionKey = roomId != null ? roomId : "default";

        if ("TV".equals(deviceType)) {
            tvSessions.put(sessionKey, session);
        } else if ("REMOTE".equals(deviceType)) {
            remoteSessions.put(sessionKey, session);
        } else {
            log.warn("Remote WS unknown device {}", context(session));
            return;
        }
        WebSocketSession peer = "TV".equals(deviceType) ? remoteSessions.get(sessionKey) : tvSessions.get(sessionKey);
        log.info("Remote WS opened {} peerOpen={}", context(session), peer != null && peer.isOpen());
    }

    private String context(WebSocketSession session) {
        Map<String, Object> attributes = session.getAttributes();
        return "attemptId=" + attributes.get("attemptId") + " deviceType=" + attributes.get("deviceType")
                + " roomId=" + attributes.get("roomId") + " session=" + session.getId();
    }

    @Override
    public void handleMessage(WebSocketSession session, WebSocketMessage<?> message) throws Exception {
        String payload = message.getPayload().toString();

        String roomId = (String) session.getAttributes().get("roomId");
        String sessionKey = roomId != null ? roomId : "default";

        WebSocketSession peer;
        if (session.equals(remoteSessions.get(sessionKey))) {
            peer = tvSessions.get(sessionKey);
        } else if (session.equals(tvSessions.get(sessionKey))) {
            peer = remoteSessions.get(sessionKey);
        } else {
            log.warn("Remote WS message from inactive session {}", context(session));
            return;
        }

        // Log only transitions, as TVs can send frequent playback status updates.
        boolean available = peer != null && peer.isOpen();
        Object previous = session.getAttributes().put("peerAvailable", available);
        if (!available) {
            if (!Boolean.FALSE.equals(previous)) log.info("Remote WS message dropped, peer unavailable {}", context(session));
            return;
        }
        peer.sendMessage(new TextMessage(payload));
        if (!Boolean.TRUE.equals(previous)) {
            log.info("Remote WS forwarding {} peerSession={}", context(session), peer.getId());
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) throws Exception {
        String msg = exception != null ? exception.getMessage() : "";
        if (exception instanceof EOFException) {
            log.debug("Remote WS client closed connection {}", context(session));
        } else if (msg != null && (msg.contains("CLOSED") || msg.contains("Broken pipe") || msg.contains("Connection reset"))) {
            log.warn("Remote WS disconnected {} error={}", context(session), exception.getClass().getSimpleName());
        } else {
            log.error("Remote WS transport error {} error={}", context(session), exception == null ? "unknown" : exception.getClass().getSimpleName());
        }
        try {
            if (session != null && session.isOpen()) {
                session.close();
            }
        } catch (Exception ignored) {
        }
        cleanupSession(session);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus closeStatus) throws Exception {
        log.info("Remote WS closed {} code={}", context(session), closeStatus.getCode());
        cleanupSession(session);
    }

    private void cleanupSession(WebSocketSession session) {
        if (session == null) return;
        String deviceType = (String) session.getAttributes().get("deviceType");
        String roomId = (String) session.getAttributes().get("roomId");
        String sessionKey = roomId != null ? roomId : "default";

        if ("TV".equals(deviceType)) {
            tvSessions.remove(sessionKey, session);
        } else if ("REMOTE".equals(deviceType)) {
            remoteSessions.remove(sessionKey, session);
        }
    }

    @Override
    public boolean supportsPartialMessages() {
        return false;
    }
}
