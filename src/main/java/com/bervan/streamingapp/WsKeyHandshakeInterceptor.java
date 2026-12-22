package com.bervan.streamingapp;

import com.bervan.logging.JsonLogger;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.util.MultiValueMap;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public class WsKeyHandshakeInterceptor implements HandshakeInterceptor {

    private final WsKeyService wsKeyService;
    private final JsonLogger log = JsonLogger.getLogger(getClass(), "streaming");

    public WsKeyHandshakeInterceptor(WsKeyService wsKeyService) {
        this.wsKeyService = wsKeyService;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler wsHandler, Map<String, Object> attributes) throws Exception {

        URI uri = request.getURI();
        MultiValueMap<String, String> params = UriComponentsBuilder.fromUri(uri).build().getQueryParams();
        String key = params.getFirst("key");
        String roomId = params.getFirst("roomId");

        String attemptId = params.getFirst("attemptId");
        String deviceType = params.getFirst("deviceType");
        log.info("Remote WS handshake attemptId={} deviceType={} roomId={}", attemptId, deviceType, roomId);
        if (key != null && roomId != null) {
            Optional<UUID> userIdOpt = wsKeyService.validateAndConsume(key, roomId);
            if (userIdOpt.isPresent()) {
                attributes.put("userId", userIdOpt.get());
                if (attemptId != null) attributes.put("attemptId", attemptId);
                log.info("Remote WS key accepted attemptId={} deviceType={} roomId={}", attemptId, deviceType, roomId);
                return true;
            }
        }
        log.warn("Remote WS handshake rejected attemptId={} deviceType={} roomId={} keyPresent={}",
                attemptId, deviceType, roomId, key != null);
        response.setStatusCode(HttpStatus.UNAUTHORIZED);
        return false;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler wsHandler, Exception exception) {
        if (exception != null) {
            log.warn("Remote WS upgrade failed attemptId={} error={}",
                    UriComponentsBuilder.fromUri(request.getURI()).build().getQueryParams().getFirst("attemptId"),
                    exception.getClass().getSimpleName());
        }
    }
}

