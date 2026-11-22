package com.aqishi.toolbox.feature.network.domain.grpc;

import com.aqishi.toolbox.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Protobuf 模式与 JSON 之间的双向编解码与示例生成器。
 */
public final class ProtoJsonConverter {

    private static final ObjectMapper MAPPER = Json.mapper();

    private ProtoJsonConverter() {}

    /**
     * 根据消息定义生成默认样例 JSON。
     */
    public static String generateSampleJson(ProtoSchema schema, String messageTypeName) {
        if (schema == null || messageTypeName == null || messageTypeName.isBlank()) {
            return "{\n}";
        }
        ProtoSchema.ProtoMessage message = schema.findMessage(messageTypeName);
        if (message == null) {
            return "{\n}";
        }
        ObjectNode root = MAPPER.createObjectNode();
        populateSampleMessage(schema, message, root, new HashSet<>());
        try {
            return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(root);
        } catch (Exception e) {
            return "{\n}";
        }
    }

    private static void populateSampleMessage(
            ProtoSchema schema,
            ProtoSchema.ProtoMessage message,
            ObjectNode target,
            Set<String> visiting
    ) {
        if (!visiting.add(message.name())) {
            // 防止递归类型自引用无限循环
            return;
        }

        for (ProtoSchema.ProtoField field : message.fields()) {
            if (field.isMap()) {
                ObjectNode mapNode = target.putObject(field.name());
                mapNode.put("key_1", "value_1");
            } else if (field.repeated()) {
                ArrayNode arr = target.putArray(field.name());
                if (isPrimitive(field.type())) {
                    addPrimitiveSampleToArray(field.type(), arr);
                } else {
                    ProtoSchema.ProtoMessage nested = schema.findMessage(field.type());
                    if (nested != null) {
                        ObjectNode child = arr.addObject();
                        populateSampleMessage(schema, nested, child, visiting);
                    }
                }
            } else if (isPrimitive(field.type())) {
                setPrimitiveSample(field.type(), target, field.name());
            } else {
                ProtoSchema.ProtoEnum protoEnum = schema.findEnum(field.type());
                if (protoEnum != null && !protoEnum.values().isEmpty()) {
                    target.put(field.name(), protoEnum.values().keySet().iterator().next());
                } else {
                    ProtoSchema.ProtoMessage nested = schema.findMessage(field.type());
                    if (nested != null) {
                        ObjectNode child = target.putObject(field.name());
                        populateSampleMessage(schema, nested, child, visiting);
                    } else {
                        target.put(field.name(), "");
                    }
                }
            }
        }
        visiting.remove(message.name());
    }

    private static boolean isPrimitive(String type) {
        return switch (type) {
            case "int32", "int64", "uint32", "uint64", "sint32", "sint64",
                 "fixed32", "sfixed32", "fixed64", "sfixed64",
                 "float", "double", "bool", "string", "bytes" -> true;
            default -> false;
        };
    }

    private static void setPrimitiveSample(String type, ObjectNode target, String fieldName) {
        switch (type) {
            case "int32", "uint32", "sint32", "fixed32", "sfixed32" -> target.put(fieldName, 0);
            case "int64", "uint64", "sint64", "fixed64", "sfixed64" -> target.put(fieldName, 0L);
            case "float" -> target.put(fieldName, 0.0f);
            case "double" -> target.put(fieldName, 0.0);
            case "bool" -> target.put(fieldName, false);
            case "bytes" -> target.put(fieldName, "");
            default -> target.put(fieldName, "");
        }
    }

    private static void addPrimitiveSampleToArray(String type, ArrayNode arr) {
        switch (type) {
            case "int32", "uint32", "sint32", "fixed32", "sfixed32" -> arr.add(0);
            case "int64", "uint64", "sint64", "fixed64", "sfixed64" -> arr.add(0L);
            case "float" -> arr.add(0.0f);
            case "double" -> arr.add(0.0);
            case "bool" -> arr.add(false);
            default -> arr.add("");
        }
    }

    /**
     * 将 JSON 文本根据给定的 Message 结构编码为 Protobuf 二进制。
     */
    public static byte[] jsonToProtobuf(ProtoSchema schema, String messageTypeName, String json) throws IOException {
        if (json == null || json.isBlank()) {
            return new byte[0];
        }
        JsonNode root = MAPPER.readTree(json);
        ProtoSchema.ProtoMessage message = schema != null ? schema.findMessage(messageTypeName) : null;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        encodeMessage(schema, message, root, out);
        return out.toByteArray();
    }

    private static void encodeMessage(
            ProtoSchema schema,
            ProtoSchema.ProtoMessage message,
            JsonNode node,
            ByteArrayOutputStream out
    ) throws IOException {
        if (!node.isObject() || message == null) {
            return;
        }

        Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            String fieldName = entry.getKey();
            JsonNode val = entry.getValue();
            if (val == null || val.isNull()) continue;

            ProtoSchema.ProtoField field = message.findFieldByName(fieldName);
            if (field == null) {
                // 尝试解析 fieldName 为数字 tag（如 "1": "value"）
                try {
                    int tagNum = Integer.parseInt(fieldName);
                    field = message.findFieldByNumber(tagNum);
                } catch (NumberFormatException ignored) {}
            }
            if (field == null) continue;

            encodeField(schema, field, val, out);
        }
    }

    private static void encodeField(
            ProtoSchema schema,
            ProtoSchema.ProtoField field,
            JsonNode val,
            ByteArrayOutputStream out
    ) throws IOException {
        int fieldNum = field.number();

        if (field.isMap()) {
            if (val.isObject()) {
                Iterator<Map.Entry<String, JsonNode>> mapEntries = val.fields();
                while (mapEntries.hasNext()) {
                    Map.Entry<String, JsonNode> mapEntry = mapEntries.next();
                    ByteArrayOutputStream entryOut = new ByteArrayOutputStream();
                    // key = 1
                    encodePrimitiveField(1, field.mapKeyType(), mapEntry.getKey(), entryOut);
                    // value = 2
                    encodePrimitiveField(2, field.mapValueType(), mapEntry.getValue().asText(), entryOut);

                    writeTag(out, fieldNum, 2);
                    writeVarint(out, entryOut.size());
                    entryOut.writeTo(out);
                }
            }
            return;
        }

        if (field.repeated()) {
            if (val.isArray()) {
                for (JsonNode item : val) {
                    encodeSingleValue(schema, field.type(), fieldNum, item, out);
                }
            }
            return;
        }

        encodeSingleValue(schema, field.type(), fieldNum, val, out);
    }

    private static void encodeSingleValue(
            ProtoSchema schema,
            String type,
            int fieldNum,
            JsonNode val,
            ByteArrayOutputStream out
    ) throws IOException {
        switch (type) {
            case "int32", "uint32" -> {
                writeTag(out, fieldNum, 0);
                writeVarint(out, val.asLong());
            }
            case "int64", "uint64" -> {
                writeTag(out, fieldNum, 0);
                writeVarint(out, val.asLong());
            }
            case "sint32" -> {
                writeTag(out, fieldNum, 0);
                int n = val.asInt();
                long zigzag = ((long) n << 1) ^ (n >> 31);
                writeVarint(out, zigzag);
            }
            case "sint64" -> {
                writeTag(out, fieldNum, 0);
                long n = val.asLong();
                long zigzag = (n << 1) ^ (n >> 63);
                writeVarint(out, zigzag);
            }
            case "bool" -> {
                writeTag(out, fieldNum, 0);
                writeVarint(out, val.asBoolean() ? 1 : 0);
            }
            case "fixed32", "sfixed32" -> {
                writeTag(out, fieldNum, 5);
                writeFixed32(out, val.asInt());
            }
            case "float" -> {
                writeTag(out, fieldNum, 5);
                writeFixed32(out, Float.floatToRawIntBits((float) val.asDouble()));
            }
            case "fixed64", "sfixed64" -> {
                writeTag(out, fieldNum, 1);
                writeFixed64(out, val.asLong());
            }
            case "double" -> {
                writeTag(out, fieldNum, 1);
                writeFixed64(out, Double.doubleToRawLongBits(val.asDouble()));
            }
            case "string" -> {
                writeTag(out, fieldNum, 2);
                byte[] b = val.asText().getBytes(StandardCharsets.UTF_8);
                writeVarint(out, b.length);
                out.write(b);
            }
            case "bytes" -> {
                writeTag(out, fieldNum, 2);
                byte[] b = val.asText().getBytes(StandardCharsets.UTF_8);
                writeVarint(out, b.length);
                out.write(b);
            }
            default -> {
                // 检查是否为 Enum
                ProtoSchema.ProtoEnum protoEnum = schema != null ? schema.findEnum(type) : null;
                if (protoEnum != null) {
                    int enumVal = 0;
                    if (val.isNumber()) {
                        enumVal = val.asInt();
                    } else {
                        Integer v = protoEnum.findNumberByName(val.asText());
                        if (v != null) enumVal = v;
                    }
                    writeTag(out, fieldNum, 0);
                    writeVarint(out, enumVal);
                    return;
                }
                // 检查是否为嵌套 Message
                ProtoSchema.ProtoMessage nested = schema != null ? schema.findMessage(type) : null;
                if (nested != null && val.isObject()) {
                    ByteArrayOutputStream subOut = new ByteArrayOutputStream();
                    encodeMessage(schema, nested, val, subOut);
                    writeTag(out, fieldNum, 2);
                    writeVarint(out, subOut.size());
                    subOut.writeTo(out);
                }
            }
        }
    }

    private static void encodePrimitiveField(int tag, String type, String textVal, ByteArrayOutputStream out) throws IOException {
        switch (type) {
            case "int32", "uint32", "int64", "uint64" -> {
                writeTag(out, tag, 0);
                writeVarint(out, Long.parseLong(textVal));
            }
            case "bool" -> {
                writeTag(out, tag, 0);
                writeVarint(out, Boolean.parseBoolean(textVal) ? 1 : 0);
            }
            default -> {
                writeTag(out, tag, 2);
                byte[] b = textVal.getBytes(StandardCharsets.UTF_8);
                writeVarint(out, b.length);
                out.write(b);
            }
        }
    }

    private static void writeTag(ByteArrayOutputStream out, int fieldNum, int wireType) {
        writeVarint(out, ((long) fieldNum << 3) | wireType);
    }

    private static void writeVarint(ByteArrayOutputStream out, long value) {
        while ((value & ~0x7FL) != 0) {
            out.write((int) ((value & 0x7F) | 0x80));
            value >>>= 7;
        }
        out.write((int) (value & 0x7F));
    }

    private static void writeFixed32(ByteArrayOutputStream out, int value) {
        out.write(value & 0xFF);
        out.write((value >>> 8) & 0xFF);
        out.write((value >>> 16) & 0xFF);
        out.write((value >>> 24) & 0xFF);
    }

    private static void writeFixed64(ByteArrayOutputStream out, long value) {
        for (int i = 0; i < 8; i++) {
            out.write((int) (value & 0xFF));
            value >>>= 8;
        }
    }

    /**
     * 将 Protobuf 二进制解码为结构化 JSON 文本。
     */
    public static String protobufToJson(ProtoSchema schema, String messageTypeName, byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return "{\n}";
        }
        ProtoSchema.ProtoMessage message = schema != null ? schema.findMessage(messageTypeName) : null;
        ObjectNode root = MAPPER.createObjectNode();
        decodeMessage(schema, message, bytes, root);
        try {
            return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(root);
        } catch (Exception e) {
            return "{}";
        }
    }

    private static void decodeMessage(
            ProtoSchema schema,
            ProtoSchema.ProtoMessage message,
            byte[] bytes,
            ObjectNode target
    ) {
        ByteBuffer buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);

        while (buf.hasRemaining()) {
            long tagAndWire = readVarint(buf);
            if (tagAndWire < 0) break;
            int wireType = (int) (tagAndWire & 0x07);
            int fieldNum = (int) (tagAndWire >>> 3);
            if (fieldNum == 0) break;

            ProtoSchema.ProtoField field = message != null ? message.findFieldByNumber(fieldNum) : null;
            String fieldName = field != null ? field.name() : String.valueOf(fieldNum);

            switch (wireType) {
                case 0 -> { // Varint
                    long val = readVarint(buf);
                    if (field != null) {
                        if ("bool".equals(field.type())) {
                            putOrAppend(target, fieldName, field.repeated(), val != 0);
                        } else {
                            ProtoSchema.ProtoEnum protoEnum = schema != null ? schema.findEnum(field.type()) : null;
                            if (protoEnum != null) {
                                String enumName = protoEnum.findNameByNumber((int) val);
                                putOrAppend(target, fieldName, field.repeated(), enumName != null ? enumName : val);
                            } else {
                                putOrAppend(target, fieldName, field.repeated(), val);
                            }
                        }
                    } else {
                        putOrAppend(target, fieldName, false, val);
                    }
                }
                case 1 -> { // Fixed64
                    if (buf.remaining() < 8) return;
                    long val = buf.getLong();
                    if (field != null && "double".equals(field.type())) {
                        putOrAppend(target, fieldName, field.repeated(), Double.longBitsToDouble(val));
                    } else {
                        putOrAppend(target, fieldName, field != null && field.repeated(), val);
                    }
                }
                case 2 -> { // Length-delimited
                    int len = (int) readVarint(buf);
                    if (len < 0 || len > buf.remaining()) return;
                    byte[] data = new byte[len];
                    buf.get(data);

                    if (field != null) {
                        if ("string".equals(field.type())) {
                            putOrAppend(target, fieldName, field.repeated(), new String(data, StandardCharsets.UTF_8));
                        } else if ("bytes".equals(field.type())) {
                            putOrAppend(target, fieldName, field.repeated(), Base64.getEncoder().encodeToString(data));
                        } else {
                            ProtoSchema.ProtoMessage nested = schema != null ? schema.findMessage(field.type()) : null;
                            if (nested != null) {
                                ObjectNode child = MAPPER.createObjectNode();
                                decodeMessage(schema, nested, data, child);
                                putOrAppendNode(target, fieldName, field.repeated(), child);
                            } else {
                                // 尝试按 UTF-8 解码，失败回退 Base64
                                String s = tryUtf8(data);
                                putOrAppend(target, fieldName, field.repeated(), s != null ? s : Base64.getEncoder().encodeToString(data));
                            }
                        }
                    } else {
                        // 启发式解析未知字段：若能解码为有效 UTF-8 则展示为字符串，否则 Base64
                        String s = tryUtf8(data);
                        putOrAppend(target, fieldName, false, s != null ? s : Base64.getEncoder().encodeToString(data));
                    }
                }
                case 5 -> { // Fixed32
                    if (buf.remaining() < 4) return;
                    int val = buf.getInt();
                    if (field != null && "float".equals(field.type())) {
                        putOrAppend(target, fieldName, field.repeated(), Float.intBitsToFloat(val));
                    } else {
                        putOrAppend(target, fieldName, field != null && field.repeated(), val);
                    }
                }
                default -> {
                    // 不支持的 WireType (如已废弃的 start/end group)，直接终止防止死循环
                    return;
                }
            }
        }
    }

    private static String tryUtf8(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return "";
        try {
            String s = new String(bytes, StandardCharsets.UTF_8);
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c < 0x20 && c != '\n' && c != '\r' && c != '\t') {
                    return null;
                }
            }
            return s;
        } catch (Exception e) {
            return null;
        }
    }

    private static void putOrAppend(ObjectNode target, String fieldName, boolean repeated, Object value) {
        if (repeated) {
            ArrayNode arr = target.has(fieldName) && target.get(fieldName).isArray()
                    ? (ArrayNode) target.get(fieldName)
                    : target.putArray(fieldName);
            if (value instanceof String s) arr.add(s);
            else if (value instanceof Long l) arr.add(l);
            else if (value instanceof Integer i) arr.add(i);
            else if (value instanceof Double d) arr.add(d);
            else if (value instanceof Float f) arr.add(f);
            else if (value instanceof Boolean b) arr.add(b);
        } else {
            if (value instanceof String s) target.put(fieldName, s);
            else if (value instanceof Long l) target.put(fieldName, l);
            else if (value instanceof Integer i) target.put(fieldName, i);
            else if (value instanceof Double d) target.put(fieldName, d);
            else if (value instanceof Float f) target.put(fieldName, f);
            else if (value instanceof Boolean b) target.put(fieldName, b);
        }
    }

    private static void putOrAppendNode(ObjectNode target, String fieldName, boolean repeated, JsonNode child) {
        if (repeated) {
            ArrayNode arr = target.has(fieldName) && target.get(fieldName).isArray()
                    ? (ArrayNode) target.get(fieldName)
                    : target.putArray(fieldName);
            arr.add(child);
        } else {
            target.set(fieldName, child);
        }
    }

    private static long readVarint(ByteBuffer buf) {
        long result = 0;
        int shift = 0;
        while (buf.hasRemaining() && shift < 64) {
            byte b = buf.get();
            result |= ((long) (b & 0x7F)) << shift;
            if ((b & 0x80) == 0) {
                return result;
            }
            shift += 7;
        }
        return -1;
    }
}
