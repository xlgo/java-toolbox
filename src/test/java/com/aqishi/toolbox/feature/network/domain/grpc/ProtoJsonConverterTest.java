package com.aqishi.toolbox.feature.network.domain.grpc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ProtoJsonConverterTest {

    private static final String PROTO = """
            syntax = "proto3";

            package test;

            enum Role {
                USER = 0;
                ADMIN = 1;
            }

            message UserInfo {
                string name = 1;
                int32 age = 2;
                bool active = 3;
                double score = 4;
                Role role = 5;
                repeated string hobbies = 6;
            }
            """;

    @Test
    void testGenerateSampleJson() throws Exception {
        ProtoSchema schema = ProtoParser.parse(PROTO);
        String sampleJson = ProtoJsonConverter.generateSampleJson(schema, "UserInfo");
        assertNotNull(sampleJson);

        ObjectMapper mapper = new ObjectMapper();
        JsonNode node = mapper.readTree(sampleJson);
        assertTrue(node.has("name"));
        assertTrue(node.has("age"));
        assertTrue(node.has("active"));
        assertTrue(node.has("score"));
        assertTrue(node.has("role"));
        assertTrue(node.has("hobbies"));
        assertTrue(node.get("hobbies").isArray());
    }

    @Test
    void testEncodeDecodeRoundTrip() throws Exception {
        ProtoSchema schema = ProtoParser.parse(PROTO);
        String inputJson = """
                {
                  "name": "Alice",
                  "age": 28,
                  "active": true,
                  "score": 98.5,
                  "role": "ADMIN",
                  "hobbies": ["reading", "coding"]
                }
                """;

        byte[] protobufBytes = ProtoJsonConverter.jsonToProtobuf(schema, "UserInfo", inputJson);
        assertTrue(protobufBytes.length > 0);

        String decodedJson = ProtoJsonConverter.protobufToJson(schema, "UserInfo", protobufBytes);
        assertNotNull(decodedJson);

        ObjectMapper mapper = new ObjectMapper();
        JsonNode node = mapper.readTree(decodedJson);
        assertEquals("Alice", node.get("name").asText());
        assertEquals(28, node.get("age").asInt());
        assertTrue(node.get("active").asBoolean());
        assertEquals(98.5, node.get("score").asDouble(), 0.001);
        assertEquals("ADMIN", node.get("role").asText());
        assertEquals(2, node.get("hobbies").size());
        assertEquals("reading", node.get("hobbies").get(0).asText());
        assertEquals("coding", node.get("hobbies").get(1).asText());
    }

    @Test
    void testEmptyPayload() throws Exception {
        ProtoSchema schema = ProtoParser.parse(PROTO);
        byte[] bytes = ProtoJsonConverter.jsonToProtobuf(schema, "UserInfo", "{}");
        assertEquals(0, bytes.length);

        String json = ProtoJsonConverter.protobufToJson(schema, "UserInfo", new byte[0]);
        assertEquals("{\n}", json);
    }
}
