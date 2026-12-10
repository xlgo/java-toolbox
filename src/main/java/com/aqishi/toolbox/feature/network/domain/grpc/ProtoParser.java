package com.aqishi.toolbox.feature.network.domain.grpc;

import com.aqishi.toolbox.util.I18n;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 纯 Java 离线 Protobuf .proto 文件解析器。
 * 支持 proto2 与 proto3 语法，解析 Package、Service、Method、Message 及 Enum。
 */
public final class ProtoParser {

    private static final Pattern TOKEN_PATTERN = Pattern.compile(
            "//[^\n\r]*|/\\*.*?\\*/|\\.?[a-zA-Z_][a-zA-Z0-9_.]*"
                    + "|\"(?:[^\"\\\\]|\\\\.)*\"|'(?:[^'\\\\]|\\\\.)*'"
                    + "|[+-]?[0-9]+(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?|[{}();=,<>\\[\\]]",
            Pattern.DOTALL
    );

    private ProtoParser() {}

    /**
     * 解析 proto 文本内容。
     *
     * @param protoContent proto 文本
     * @return 解析后的 ProtoSchema
     * @throws IllegalArgumentException 当语法出现严重错误时抛出
     */
    public static ProtoSchema parse(String protoContent) {
        if (protoContent == null || protoContent.isBlank()) {
            return new ProtoSchema("proto3", "");
        }

        List<String> tokens = tokenize(protoContent);
        int[] pos = new int[]{0};

        String syntax = "proto3";
        String packageName = "";
        ProtoSchema schema = new ProtoSchema(syntax, packageName);

        while (pos[0] < tokens.size()) {
            String token = tokens.get(pos[0]);

            if ("syntax".equals(token)) {
                pos[0]++;
                expect(tokens, pos, "=");
                syntax = unquote(expectToken(tokens, pos));
                schema.setSyntax(syntax);
                expect(tokens, pos, ";");
            } else if ("package".equals(token)) {
                pos[0]++;
                packageName = expectToken(tokens, pos);
                schema.setPackageName(packageName);
                expect(tokens, pos, ";");
            } else if ("import".equals(token)) {
                pos[0]++;
                String path = expectToken(tokens, pos);
                if ("public".equals(path) || "weak".equals(path)) {
                    path = expectToken(tokens, pos);
                }
                schema.addImport(unquote(path));
                expect(tokens, pos, ";");
            } else if ("option".equals(token)) {
                skipOption(tokens, pos);
            } else if ("service".equals(token)) {
                pos[0]++;
                ProtoSchema.ProtoService service = parseService(tokens, pos, packageName);
                schema.addService(service);
            } else if ("message".equals(token)) {
                pos[0]++;
                ProtoSchema.ProtoMessage message = parseMessage(tokens, pos, "");
                schema.addMessage(message);
            } else if ("enum".equals(token)) {
                pos[0]++;
                ProtoSchema.ProtoEnum protoEnum = parseEnum(tokens, pos);
                schema.addEnum(protoEnum);
            } else {
                // 忽略未知顶层声明
                pos[0]++;
            }
        }

        return schema;
    }

    private static ProtoSchema.ProtoService parseService(List<String> tokens, int[] pos, String packageName) {
        String serviceName = expectToken(tokens, pos);
        expect(tokens, pos, "{");

        String fullServiceName = (packageName.isEmpty() ? "" : packageName + ".") + serviceName;
        List<ProtoSchema.ProtoMethod> methods = new ArrayList<>();

        while (pos[0] < tokens.size() && !"}".equals(tokens.get(pos[0]))) {
            String token = tokens.get(pos[0]);
            if ("rpc".equals(token)) {
                pos[0]++;
                String methodName = expectToken(tokens, pos);
                expect(tokens, pos, "(");

                boolean clientStreaming = false;
                if ("stream".equals(tokens.get(pos[0]))) {
                    clientStreaming = true;
                    pos[0]++;
                }
                String inputType = expectToken(tokens, pos);
                expect(tokens, pos, ")");

                expect(tokens, pos, "returns");
                expect(tokens, pos, "(");

                boolean serverStreaming = false;
                if ("stream".equals(tokens.get(pos[0]))) {
                    serverStreaming = true;
                    pos[0]++;
                }
                String outputType = expectToken(tokens, pos);
                expect(tokens, pos, ")");

                // 方法体可能为 ';' 或 '{ ... }'
                if (pos[0] < tokens.size() && ";".equals(tokens.get(pos[0]))) {
                    pos[0]++;
                } else if (pos[0] < tokens.size() && "{".equals(tokens.get(pos[0]))) {
                    skipBlock(tokens, pos);
                }

                String fullMethodName = fullServiceName + "/" + methodName;
                methods.add(new ProtoSchema.ProtoMethod(
                        methodName, fullMethodName, inputType, outputType, clientStreaming, serverStreaming
                ));
            } else if ("option".equals(token)) {
                skipOption(tokens, pos);
            } else {
                pos[0]++;
            }
        }

        expect(tokens, pos, "}");
        return new ProtoSchema.ProtoService(serviceName, fullServiceName, methods);
    }

    private static ProtoSchema.ProtoMessage parseMessage(List<String> tokens, int[] pos, String parentPrefix) {
        String messageName = expectToken(tokens, pos);
        String fullName = parentPrefix.isEmpty() ? messageName : parentPrefix + "." + messageName;
        expect(tokens, pos, "{");

        List<ProtoSchema.ProtoField> fields = new ArrayList<>();
        Map<String, ProtoSchema.ProtoMessage> nestedMessages = new LinkedHashMap<>();
        Map<String, ProtoSchema.ProtoEnum> nestedEnums = new LinkedHashMap<>();

        while (pos[0] < tokens.size() && !"}".equals(tokens.get(pos[0]))) {
            String token = tokens.get(pos[0]);

            if ("message".equals(token)) {
                pos[0]++;
                ProtoSchema.ProtoMessage nested = parseMessage(tokens, pos, fullName);
                nestedMessages.put(nested.name(), nested);
            } else if ("enum".equals(token)) {
                pos[0]++;
                ProtoSchema.ProtoEnum nestedEnum = parseEnum(tokens, pos);
                nestedEnums.put(nestedEnum.name(), nestedEnum);
            } else if ("option".equals(token)) {
                skipOption(tokens, pos);
            } else if ("reserved".equals(token)) {
                skipUntilSemicolon(tokens, pos);
            } else if ("map".equals(token)) {
                pos[0]++;
                expect(tokens, pos, "<");
                String keyType = expectToken(tokens, pos);
                expect(tokens, pos, ",");
                String valType = expectToken(tokens, pos);
                expect(tokens, pos, ">");
                String fieldName = expectToken(tokens, pos);
                expect(tokens, pos, "=");
                int fieldNum = Integer.parseInt(expectToken(tokens, pos));
                Map<String, String> options = readFieldOptions(tokens, pos);
                expect(tokens, pos, ";");

                fields.add(new ProtoSchema.ProtoField(
                        fieldName, fieldNum, "map<" + keyType + "," + valType + ">",
                        false, false, true, keyType, valType, false, null, options.get("json_name"), null
                ));
            } else {
                // 普通字段，可能带 repeated, optional, required 修饰符
                boolean repeated = false;
                boolean optional = false;
                boolean required = false;

                if ("repeated".equals(token)) {
                    repeated = true;
                    pos[0]++;
                    token = tokens.get(pos[0]);
                } else if ("optional".equals(token)) {
                    optional = true;
                    pos[0]++;
                    token = tokens.get(pos[0]);
                } else if ("required".equals(token)) {
                    required = true;
                    pos[0]++;
                    token = tokens.get(pos[0]);
                }

                String fieldType = token;
                pos[0]++;
                String fieldName = expectToken(tokens, pos);
                expect(tokens, pos, "=");
                int fieldNum = Integer.parseInt(expectToken(tokens, pos));
                Map<String, String> options = readFieldOptions(tokens, pos);
                expect(tokens, pos, ";");

                fields.add(new ProtoSchema.ProtoField(
                        fieldName, fieldNum, fieldType, repeated, optional, false, null, null,
                        required, options.containsKey("packed") ? Boolean.valueOf(options.get("packed")) : null,
                        options.get("json_name"), options.get("default")
                ));
            }
        }

        expect(tokens, pos, "}");
        return new ProtoSchema.ProtoMessage(fullName, fields, nestedMessages, nestedEnums);
    }

    private static ProtoSchema.ProtoEnum parseEnum(List<String> tokens, int[] pos) {
        String enumName = expectToken(tokens, pos);
        expect(tokens, pos, "{");

        Map<String, Integer> values = new LinkedHashMap<>();

        while (pos[0] < tokens.size() && !"}".equals(tokens.get(pos[0]))) {
            String token = tokens.get(pos[0]);
            if ("option".equals(token)) {
                skipOption(tokens, pos);
            } else if ("reserved".equals(token)) {
                skipUntilSemicolon(tokens, pos);
            } else {
                String valName = token;
                pos[0]++;
                expect(tokens, pos, "=");
                int valNum = Integer.parseInt(expectToken(tokens, pos));
                readFieldOptions(tokens, pos);
                expect(tokens, pos, ";");
                values.put(valName, valNum);
            }
        }

        expect(tokens, pos, "}");
        return new ProtoSchema.ProtoEnum(enumName, values);
    }

    private static void skipOption(List<String> tokens, int[] pos) {
        pos[0]++; // 'option'
        skipUntilSemicolon(tokens, pos);
    }

    private static void skipUntilSemicolon(List<String> tokens, int[] pos) {
        while (pos[0] < tokens.size()) {
            if (";".equals(tokens.get(pos[0]))) {
                pos[0]++;
                break;
            }
            pos[0]++;
        }
    }

    private static Map<String, String> readFieldOptions(List<String> tokens, int[] pos) {
        if (pos[0] >= tokens.size() || !"[".equals(tokens.get(pos[0]))) {
            return Map.of();
        }
        pos[0]++;
        Map<String, String> options = new HashMap<>();
        int nesting = 0;
        while (true) {
            String token = expectToken(tokens, pos);
            if (nesting == 0 && "]".equals(token)) {
                return options;
            }
            if (nesting == 0 && Set.of("packed", "default", "json_name").contains(token)) {
                expect(tokens, pos, "=");
                options.put(token, unquote(expectToken(tokens, pos)));
            } else if ("(".equals(token) || "[".equals(token) || "{".equals(token)) {
                nesting++;
            } else if (")".equals(token) || "]".equals(token) || "}".equals(token)) {
                nesting--;
            }
        }
    }

    private static void skipBlock(List<String> tokens, int[] pos) {
        int depth = 0;
        while (pos[0] < tokens.size()) {
            String t = tokens.get(pos[0]);
            pos[0]++;
            if ("{".equals(t)) {
                depth++;
            } else if ("}".equals(t)) {
                depth--;
                if (depth <= 0) break;
            }
        }
    }

    private static String expectToken(List<String> tokens, int[] pos) {
        if (pos[0] >= tokens.size()) {
            throw new IllegalArgumentException(I18n.get("tool.grpc.proto.eof"));
        }
        return tokens.get(pos[0]++);
    }

    private static void expect(List<String> tokens, int[] pos, String expected) {
        String token = expectToken(tokens, pos);
        if (!expected.equals(token)) {
            throw new IllegalArgumentException(I18n.get("tool.grpc.proto.syntaxError", expected, token));
        }
    }

    private static String unquote(String s) {
        if (s != null && s.length() >= 2 && (s.startsWith("\"") && s.endsWith("\"") || s.startsWith("'") && s.endsWith("'"))) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }

    private static List<String> tokenize(String content) {
        List<String> tokens = new ArrayList<>();
        Matcher matcher = TOKEN_PATTERN.matcher(content);
        while (matcher.find()) {
            String tok = matcher.group();
            if (tok.startsWith("//") || tok.startsWith("/*")) {
                // 跳过注释
                continue;
            }
            tokens.add(tok);
        }
        return tokens;
    }
}
