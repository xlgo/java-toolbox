package com.aqishi.toolbox.feature.network.domain.grpc;

import com.google.protobuf.AnyProto;
import com.google.protobuf.DescriptorProtos.DescriptorProto;
import com.google.protobuf.DescriptorProtos.EnumDescriptorProto;
import com.google.protobuf.DescriptorProtos.EnumOptions;
import com.google.protobuf.DescriptorProtos.EnumValueDescriptorProto;
import com.google.protobuf.DescriptorProtos.FieldDescriptorProto;
import com.google.protobuf.DescriptorProtos.FieldDescriptorProto.Label;
import com.google.protobuf.DescriptorProtos.FieldDescriptorProto.Type;
import com.google.protobuf.DescriptorProtos.FieldOptions;
import com.google.protobuf.DescriptorProtos.FileDescriptorProto;
import com.google.protobuf.DescriptorProtos.MessageOptions;
import com.google.protobuf.DescriptorProtos.OneofDescriptorProto;
import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.DescriptorValidationException;
import com.google.protobuf.Descriptors.FileDescriptor;
import com.google.protobuf.DurationProto;
import com.google.protobuf.EmptyProto;
import com.google.protobuf.FieldMaskProto;
import com.google.protobuf.StructProto;
import com.google.protobuf.TimestampProto;
import com.google.protobuf.WrappersProto;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Builds the runtime Protobuf descriptors for schema definitions parsed by the client. */
final class ProtoDescriptors {
    private static final Map<String, FileDescriptor> WELL_KNOWN = List.of(
            AnyProto.getDescriptor(), DurationProto.getDescriptor(), EmptyProto.getDescriptor(),
            FieldMaskProto.getDescriptor(), StructProto.getDescriptor(), TimestampProto.getDescriptor(),
            WrappersProto.getDescriptor())
            .stream().collect(Collectors.toUnmodifiableMap(FileDescriptor::getName, Function.identity()));

    private ProtoDescriptors() {}

    static FileDescriptor build(ProtoSchema schema) {
        String syntax = schema.getSyntax();
        if (!"proto2".equals(syntax) && !"proto3".equals(syntax)) {
            throw new IllegalArgumentException("Unsupported Protobuf syntax: " + syntax);
        }
        var file = FileDescriptorProto.newBuilder().setName("request.proto").setSyntax(syntax)
                .setPackage(schema.getPackageName());
        boolean proto3 = "proto3".equals(syntax);
        schema.getMessages().values().forEach(message -> file.addMessageType(message(message, proto3)));
        schema.getEnums().values().forEach(value -> file.addEnumType(enumType(value)));
        List<FileDescriptor> imports = schema.imports().stream()
                .filter(WELL_KNOWN::containsKey).map(WELL_KNOWN::get).toList();
        imports.forEach(dependency -> file.addDependency(dependency.getName()));

        try {
            return FileDescriptor.buildFrom(file.build(), imports.toArray(FileDescriptor[]::new));
        } catch (DescriptorValidationException error) {
            throw new IllegalArgumentException(error.getMessage(), error);
        }
    }

    static Descriptor findMessage(FileDescriptor file, String name) {
        String type = name.startsWith(".") ? name.substring(1) : name;
        Descriptor message = findInFile(file, type);
        if (message != null) {
            return message;
        }
        for (FileDescriptor dependency : file.getDependencies()) {
            message = findInFile(dependency, type);
            if (message != null) {
                return message;
            }
        }
        throw new IllegalArgumentException("Undefined Protobuf message: " + name);
    }

    private static Descriptor findInFile(FileDescriptor file, String type) {
        String prefix = file.getPackage() + ".";
        String localName = type.startsWith(prefix) ? type.substring(prefix.length()) : type;
        String[] names = localName.split("\\.");
        Descriptor descriptor = file.findMessageTypeByName(names[0]);
        for (int index = 1; index < names.length && descriptor != null; index++) {
            descriptor = descriptor.findNestedTypeByName(names[index]);
        }
        return descriptor;
    }

    private static DescriptorProto message(ProtoSchema.ProtoMessage message, boolean proto3) {
        String name = message.name();
        var definition = DescriptorProto.newBuilder().setName(name.substring(name.lastIndexOf('.') + 1));
        message.nestedMessages().values().forEach(child -> definition.addNestedType(message(child, proto3)));
        message.nestedEnums().values().forEach(value -> definition.addEnumType(enumType(value)));

        for (ProtoSchema.ProtoField field : message.fields()) {
            var descriptor = FieldDescriptorProto.newBuilder()
                    .setName(field.name()).setNumber(field.number());
            if (field.isMap()) {
                String entryName = mapEntryName(field.name());
                definition.addNestedType(DescriptorProto.newBuilder().setName(entryName)
                        .setOptions(MessageOptions.newBuilder().setMapEntry(true))
                        .addField(field("key", 1, field.mapKeyType(), Label.LABEL_OPTIONAL))
                        .addField(field("value", 2, field.mapValueType(), Label.LABEL_OPTIONAL)));
                descriptor.setLabel(Label.LABEL_REPEATED).setType(Type.TYPE_MESSAGE).setTypeName(entryName);
            } else {
                setType(descriptor, field.type());
                descriptor.setLabel(fieldLabel(field));
                if (proto3 && field.optional()) {
                    descriptor.setProto3Optional(true).setOneofIndex(definition.getOneofDeclCount());
                    definition.addOneofDecl(OneofDescriptorProto.newBuilder().setName("_" + field.name()));
                }
            }
            if (field.packed() != null) {
                descriptor.setOptions(FieldOptions.newBuilder().setPacked(field.packed()));
            }
            if (field.jsonName() != null) {
                descriptor.setJsonName(field.jsonName());
            }
            if (field.defaultValue() != null) {
                descriptor.setDefaultValue(field.defaultValue());
            }
            definition.addField(descriptor);
        }
        return definition.build();
    }

    private static Label fieldLabel(ProtoSchema.ProtoField field) {
        if (field.repeated()) {
            return Label.LABEL_REPEATED;
        }
        return field.required() ? Label.LABEL_REQUIRED : Label.LABEL_OPTIONAL;
    }

    private static FieldDescriptorProto field(String name, int number, String type, Label label) {
        var field = FieldDescriptorProto.newBuilder().setName(name).setNumber(number).setLabel(label);
        setType(field, type);
        return field.build();
    }

    private static void setType(FieldDescriptorProto.Builder field, String type) {
        switch (type) {
            case "double", "float", "int64", "uint64", "int32", "fixed64", "fixed32", "bool",
                    "string", "bytes", "uint32", "sfixed32", "sfixed64", "sint32", "sint64" ->
                    field.setType(Type.valueOf("TYPE_" + type.toUpperCase(Locale.ROOT)));
            default -> field.setTypeName(type);
        }
    }

    private static String mapEntryName(String fieldName) {
        StringBuilder name = new StringBuilder();
        for (String word : fieldName.split("_")) {
            if (!word.isEmpty()) {
                name.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
            }
        }
        return name.append("Entry").toString();
    }

    private static EnumDescriptorProto enumType(ProtoSchema.ProtoEnum value) {
        var result = EnumDescriptorProto.newBuilder().setName(value.name());
        var numbers = new HashSet<Integer>();
        value.values().forEach((name, number) -> {
            result.addValue(EnumValueDescriptorProto.newBuilder().setName(name).setNumber(number));
            if (!numbers.add(number)) {
                result.setOptions(EnumOptions.newBuilder().setAllowAlias(true));
            }
        });
        return result.build();
    }
}
