package com.aqishi.toolbox.feature.network.domain.grpc;

import com.aqishi.toolbox.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.protobuf.ByteString;
import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.EnumValueDescriptor;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.DynamicMessage;
import com.google.protobuf.UninitializedMessageException;
import com.google.protobuf.util.JsonFormat;

import java.io.IOException;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;

/** Converts JSON and Protobuf messages using the selected RPC message descriptors. */
public final class ProtoJsonConverter {
    private static final ObjectMapper MAPPER = Json.mapper();
    private static final JsonFormat.Parser PARSER = JsonFormat.parser();
    private static final JsonFormat.Printer PRINTER = JsonFormat.printer().preservingProtoFieldNames();

    private ProtoJsonConverter() {}

    public static String generateSampleJson(ProtoSchema schema, String messageTypeName) throws IOException {
        JsonNode sample = sampleMessage(schema.messageDescriptor(messageTypeName), new HashSet<>());
        return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(sample);
    }

    public static byte[] jsonToProtobuf(ProtoSchema schema, String messageTypeName, String json) throws IOException {
        Descriptor type = schema.messageDescriptor(messageTypeName);
        DynamicMessage.Builder builder = DynamicMessage.newBuilder(type);
        if (json != null && !json.isBlank()) {
            JsonNode input = MAPPER.readTree(json);
            normalizeNumericKeys(input, type);
            PARSER.merge(input.toString(), builder);
        }
        try {
            return builder.build().toByteArray();
        } catch (UninitializedMessageException error) {
            throw error.asInvalidProtocolBufferException();
        }
    }

    public static String protobufToJson(Descriptor type, byte[] bytes) throws IOException {
        return PRINTER.print(DynamicMessage.parseFrom(type, bytes == null ? new byte[0] : bytes));
    }

    public static String protobufToJson(ProtoSchema schema, String messageTypeName, byte[] bytes) throws IOException {
        return protobufToJson(schema.messageDescriptor(messageTypeName), bytes);
    }

    private static JsonNode sampleMessage(Descriptor message, Set<Descriptor> visiting) throws IOException {
        if ("google.protobuf".equals(message.getFile().getPackage())) {
            return MAPPER.readTree(PRINTER.print(DynamicMessage.getDefaultInstance(message)));
        }
        ObjectNode sample = MAPPER.createObjectNode();
        if (!visiting.add(message)) {
            return sample;
        }
        for (FieldDescriptor field : message.getFields()) {
            if (field.isMapField()) {
                sample.putObject(field.getName());
            } else if (field.isRepeated()) {
                sample.putArray(field.getName()).add(sampleField(field, visiting));
            } else {
                sample.set(field.getName(), sampleField(field, visiting));
            }
        }
        visiting.remove(message);
        return sample;
    }

    private static JsonNode sampleField(FieldDescriptor field, Set<Descriptor> visiting) throws IOException {
        if (field.getJavaType() == FieldDescriptor.JavaType.MESSAGE) {
            return sampleMessage(field.getMessageType(), visiting);
        }
        Object defaultValue = field.isRepeated() ? repeatedSample(field) : field.getDefaultValue();
        return switch (field.getType()) {
            case INT64, SINT64, SFIXED64 -> MAPPER.valueToTree(defaultValue.toString());
            case UINT64, FIXED64 -> MAPPER.valueToTree(Long.toUnsignedString((Long) defaultValue));
            case UINT32, FIXED32 -> MAPPER.valueToTree(Integer.toUnsignedLong((Integer) defaultValue));
            case BYTES -> MAPPER.valueToTree(Base64.getEncoder().encodeToString(((ByteString) defaultValue).toByteArray()));
            case ENUM -> MAPPER.valueToTree(((EnumValueDescriptor) defaultValue).getName());
            default -> MAPPER.valueToTree(defaultValue);
        };
    }

    private static Object repeatedSample(FieldDescriptor field) {
        return switch (field.getJavaType()) {
            case INT -> 0;
            case LONG -> 0L;
            case FLOAT -> 0.0f;
            case DOUBLE -> 0.0;
            case BOOLEAN -> false;
            case STRING -> "";
            case BYTE_STRING -> ByteString.EMPTY;
            case ENUM -> field.getEnumType().getValues().get(0);
            case MESSAGE -> throw new IllegalArgumentException(field.getFullName());
        };
    }

    /** Retains numeric field names accepted by the original editor. */
    private static void normalizeNumericKeys(JsonNode input, Descriptor type) {
        if (!(input instanceof ObjectNode object) || "google.protobuf".equals(type.getFile().getPackage())) {
            return;
        }
        for (FieldDescriptor field : type.getFields()) {
            JsonNode numericValue = object.remove(Integer.toString(field.getNumber()));
            JsonNode value = object.get(field.getName());
            if (value == null) {
                value = object.get(field.getJsonName());
            }
            if (value == null && numericValue != null) {
                value = numericValue;
                object.set(field.getName(), value);
            }
            if (value == null || field.getJavaType() != FieldDescriptor.JavaType.MESSAGE) {
                continue;
            }
            if (field.isMapField()) {
                FieldDescriptor mapValue = field.getMessageType().findFieldByNumber(2);
                if (mapValue.getJavaType() == FieldDescriptor.JavaType.MESSAGE) {
                    value.elements().forEachRemaining(entry -> normalizeNumericKeys(entry, mapValue.getMessageType()));
                }
            } else if (field.isRepeated() && value.isArray()) {
                value.elements().forEachRemaining(entry -> normalizeNumericKeys(entry, field.getMessageType()));
            } else {
                normalizeNumericKeys(value, field.getMessageType());
            }
        }
    }
}
