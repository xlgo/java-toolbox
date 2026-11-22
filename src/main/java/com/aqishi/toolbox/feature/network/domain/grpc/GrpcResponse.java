package com.aqishi.toolbox.feature.network.domain.grpc;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * gRPC 调用响应结果。
 */
public record GrpcResponse(
        int statusCode,
        String statusName,
        String statusDescription,
        long durationMs,
        byte[] responseBytes,
        List<byte[]> streamBytes,
        Map<String, String> trailers
) {
    public GrpcResponse {
        responseBytes = responseBytes == null ? new byte[0] : responseBytes;
        streamBytes = streamBytes == null ? Collections.emptyList() : Collections.unmodifiableList(streamBytes);
        trailers = trailers == null ? Collections.emptyMap() : Collections.unmodifiableMap(trailers);
    }

    public boolean isSuccess() {
        return statusCode == 0;
    }
}
