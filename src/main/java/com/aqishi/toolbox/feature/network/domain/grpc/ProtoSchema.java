package com.aqishi.toolbox.feature.network.domain.grpc;

import java.util.*;

/**
 * gRPC Proto 模式元数据模型。
 * 用于描述从 .proto 文件中解析出的 Package、Service、Method、Message 及 Enum 定义。
 */
public final class ProtoSchema {

    private String syntax;
    private String packageName;
    private final Map<String, ProtoService> services = new LinkedHashMap<>();
    private final Map<String, ProtoMessage> messages = new LinkedHashMap<>();
    private final Map<String, ProtoEnum> enums = new LinkedHashMap<>();

    public ProtoSchema(String syntax, String packageName) {
        this.syntax = syntax == null || syntax.isBlank() ? "proto3" : syntax.trim();
        this.packageName = packageName == null ? "" : packageName.trim();
    }

    public void setSyntax(String syntax) {
        this.syntax = syntax == null || syntax.isBlank() ? "proto3" : syntax.trim();
    }

    public void setPackageName(String packageName) {
        this.packageName = packageName == null ? "" : packageName.trim();
    }

    public String getSyntax() {
        return syntax;
    }

    public String getPackageName() {
        return packageName;
    }

    public Map<String, ProtoService> getServices() {
        return Collections.unmodifiableMap(services);
    }

    public Map<String, ProtoMessage> getMessages() {
        return Collections.unmodifiableMap(messages);
    }

    public Map<String, ProtoEnum> getEnums() {
        return Collections.unmodifiableMap(enums);
    }

    public void addService(ProtoService service) {
        services.put(service.name(), service);
    }

    public void addMessage(ProtoMessage message) {
        messages.put(message.name(), message);
    }

    public void addEnum(ProtoEnum protoEnum) {
        enums.put(protoEnum.name(), protoEnum);
    }

    public ProtoMessage findMessage(String name) {
        if (name == null) return null;
        ProtoMessage msg = messages.get(name);
        if (msg != null) return msg;
        // 尝试剥离 package 前缀或查找短名
        for (Map.Entry<String, ProtoMessage> entry : messages.entrySet()) {
            if (entry.getKey().endsWith("." + name) || name.endsWith("." + entry.getKey())) {
                return entry.getValue();
            }
        }
        return null;
    }

    public ProtoEnum findEnum(String name) {
        if (name == null) return null;
        ProtoEnum en = enums.get(name);
        if (en != null) return en;
        for (Map.Entry<String, ProtoEnum> entry : enums.entrySet()) {
            if (entry.getKey().endsWith("." + name) || name.endsWith("." + entry.getKey())) {
                return entry.getValue();
            }
        }
        return null;
    }

    /**
     * gRPC 服务描述。
     */
    public record ProtoService(String name, String fullServiceName, List<ProtoMethod> methods) {
        public ProtoMethod findMethod(String methodName) {
            for (ProtoMethod m : methods) {
                if (m.name().equals(methodName)) return m;
            }
            return null;
        }
    }

    /**
     * gRPC RPC 方法描述。
     */
    public record ProtoMethod(
            String name,
            String fullMethodName,
            String inputType,
            String outputType,
            boolean clientStreaming,
            boolean serverStreaming
    ) {}

    /**
     * Protobuf Message 描述。
     */
    public record ProtoMessage(
            String name,
            List<ProtoField> fields,
            Map<String, ProtoMessage> nestedMessages,
            Map<String, ProtoEnum> nestedEnums
    ) {
        public ProtoField findFieldByName(String fieldName) {
            for (ProtoField f : fields) {
                if (f.name().equals(fieldName)) return f;
            }
            return null;
        }

        public ProtoField findFieldByNumber(int number) {
            for (ProtoField f : fields) {
                if (f.number() == number) return f;
            }
            return null;
        }
    }

    /**
     * Protobuf 字段描述。
     */
    public record ProtoField(
            String name,
            int number,
            String type,
            boolean repeated,
            boolean optional,
            boolean isMap,
            String mapKeyType,
            String mapValueType
    ) {}

    /**
     * Protobuf Enum 描述。
     */
    public record ProtoEnum(String name, Map<String, Integer> values) {
        public String findNameByNumber(int number) {
            for (Map.Entry<String, Integer> entry : values.entrySet()) {
                if (entry.getValue() == number) return entry.getKey();
            }
            return null;
        }

        public Integer findNumberByName(String name) {
            return values.get(name);
        }
    }
}
