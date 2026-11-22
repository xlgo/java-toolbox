package com.aqishi.toolbox.feature.network.domain.grpc;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * gRPC 请求载荷与调用参数。
 */
public record GrpcRequest(
        String host,
        int port,
        boolean useTls,
        String fullServiceName,
        String methodName,
        int timeoutSeconds,
        Map<String, String> metadata,
        byte[] requestBytes,
        boolean serverStreaming
) {
    public GrpcRequest {
        metadata = metadata == null ? Collections.emptyMap() : Collections.unmodifiableMap(new LinkedHashMap<>(metadata));
        requestBytes = requestBytes == null ? new byte[0] : requestBytes;
    }

    public String fullMethodPath() {
        if (fullServiceName == null || fullServiceName.isBlank()) {
            return methodName;
        }
        return fullServiceName + "/" + methodName;
    }
}
