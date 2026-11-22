package com.aqishi.toolbox.feature.network.domain.grpc;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ProtoParserTest {

    private static final String TEST_PROTO = """
            syntax = "proto3";

            package test.order;

            enum OrderStatus {
                PENDING = 0;
                PAID = 1;
                SHIPPED = 2;
            }

            message OrderItem {
                string item_id = 1;
                int32 quantity = 2;
                double price = 3;
            }

            message CreateOrderRequest {
                string order_id = 1;
                int64 user_id = 2;
                repeated OrderItem items = 3;
                OrderStatus status = 4;
                map<string, string> tags = 5;
            }

            message CreateOrderResponse {
                bool success = 1;
                string message = 2;
            }

            service OrderService {
                rpc CreateOrder (CreateOrderRequest) returns (CreateOrderResponse);
                rpc StreamOrders (CreateOrderRequest) returns (stream CreateOrderResponse);
            }
            """;

    @Test
    void testParseServicesAndMethods() {
        ProtoSchema schema = ProtoParser.parse(TEST_PROTO);
        assertEquals("proto3", schema.getSyntax());
        assertEquals("test.order", schema.getPackageName());

        assertTrue(schema.getServices().containsKey("OrderService"));
        ProtoSchema.ProtoService service = schema.getServices().get("OrderService");
        assertEquals("test.order.OrderService", service.fullServiceName());
        assertEquals(2, service.methods().size());

        ProtoSchema.ProtoMethod unary = service.findMethod("CreateOrder");
        assertNotNull(unary);
        assertFalse(unary.clientStreaming());
        assertFalse(unary.serverStreaming());
        assertEquals("CreateOrderRequest", unary.inputType());
        assertEquals("CreateOrderResponse", unary.outputType());

        ProtoSchema.ProtoMethod stream = service.findMethod("StreamOrders");
        assertNotNull(stream);
        assertFalse(stream.clientStreaming());
        assertTrue(stream.serverStreaming());
    }

    @Test
    void testParseMessagesAndEnums() {
        ProtoSchema schema = ProtoParser.parse(TEST_PROTO);

        assertTrue(schema.getEnums().containsKey("OrderStatus"));
        ProtoSchema.ProtoEnum orderStatus = schema.getEnums().get("OrderStatus");
        assertEquals(0, orderStatus.findNumberByName("PENDING"));
        assertEquals("PAID", orderStatus.findNameByNumber(1));

        assertTrue(schema.getMessages().containsKey("CreateOrderRequest"));
        ProtoSchema.ProtoMessage req = schema.getMessages().get("CreateOrderRequest");
        assertEquals(5, req.fields().size());

        ProtoSchema.ProtoField itemsField = req.findFieldByName("items");
        assertNotNull(itemsField);
        assertTrue(itemsField.repeated());
        assertEquals("OrderItem", itemsField.type());

        ProtoSchema.ProtoField tagsField = req.findFieldByName("tags");
        assertNotNull(tagsField);
        assertTrue(tagsField.isMap());
        assertEquals("string", tagsField.mapKeyType());
        assertEquals("string", tagsField.mapValueType());
    }

    @Test
    void testParseEmptyOrNull() {
        ProtoSchema schema1 = ProtoParser.parse("");
        assertNotNull(schema1);
        assertTrue(schema1.getServices().isEmpty());

        ProtoSchema schema2 = ProtoParser.parse(null);
        assertNotNull(schema2);
        assertTrue(schema2.getServices().isEmpty());
    }
}
