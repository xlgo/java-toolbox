import asyncio
import json
import unittest

from websockets.asyncio.client import connect
from websockets.asyncio.server import serve

from tools.desktop_signal_server import MAX_MESSAGE_BYTES, SignalRelay, healthcheck


async def ws_send(socket, **message):
    await socket.send(json.dumps(message))


async def tcp_send(writer, **message):
    data = json.dumps(message).encode("utf-8")
    writer.write(len(data).to_bytes(4, "big") + data)
    await writer.drain()


async def read_tcp(reader):
    size = int.from_bytes(await reader.readexactly(4), "big")
    return (await reader.readexactly(size)).decode("utf-8")


async def receive_kind(receive, kind):
    async with asyncio.timeout(5):
        while True:
            message = json.loads(await receive())
            if message["type"] == kind:
                return message


class DesktopSignalServerTest(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.relay = SignalRelay()
        self.ws = await serve(self.relay.websocket, "127.0.0.1", 0, process_request=healthcheck)
        self.tcp = await asyncio.start_server(self.relay.tcp, "127.0.0.1", 0)
        self.ws_port = self.ws.sockets[0].getsockname()[1]
        self.tcp_port = self.tcp.sockets[0].getsockname()[1]
        self.addAsyncCleanup(self.close_servers)

    async def close_servers(self):
        self.ws.close()
        self.tcp.close()
        await self.relay.close_clients()
        await self.ws.wait_closed()
        await self.tcp.wait_closed()

    async def open_tcp(self):
        reader, writer = await asyncio.open_connection("127.0.0.1", self.tcp_port)
        self.addAsyncCleanup(writer.wait_closed)
        self.addCleanup(writer.close)
        return reader, writer

    def open_ws(self):
        return connect(f"ws://127.0.0.1:{self.ws_port}/", proxy=None)

    async def test_websocket_and_tcp_share_members_and_exchange_signaling(self):
        reader, writer = await self.open_tcp()
        async with self.open_ws() as controller:
            await tcp_send(writer, type="join", id="host", group="support", name="被控端")
            self.assertEqual("host", (await receive_kind(lambda: read_tcp(reader), "joined"))["id"])

            await ws_send(controller, type="join", id="controller", group="support")
            self.assertEqual("controller", (await receive_kind(controller.recv, "joined"))["id"])
            peers = await receive_kind(controller.recv, "peers")
            self.assertEqual({"host", "controller"}, {peer["id"] for peer in peers["peers"]})

            await ws_send(controller, type="offer", to="host", sdp="demo-offer")
            offer = await receive_kind(lambda: read_tcp(reader), "offer")
            self.assertEqual(("controller", "demo-offer"), (offer["from"], offer["sdp"]))

            await tcp_send(writer, type="answer", to="controller", sdp="demo-answer")
            answer = await receive_kind(controller.recv, "answer")
            self.assertEqual(("host", "demo-answer"), (answer["from"], answer["sdp"]))

            await tcp_send(writer, type="ice", to="controller", candidate={"candidate": "demo-ice"})
            ice = await receive_kind(controller.recv, "ice")
            self.assertEqual("demo-ice", ice["candidate"]["candidate"])

            await ws_send(controller, type="msg", to="host", data="eA==")
            self.assertEqual(
                {"type": "msg", "from": "controller", "msg": "eA==", "data": "eA=="},
                await receive_kind(lambda: read_tcp(reader), "msg"),
            )
            await tcp_send(writer, type="ping")
            await receive_kind(lambda: read_tcp(reader), "pong")

    async def test_id_collision_and_different_rooms(self):
        reader, writer = await self.open_tcp()
        async with self.open_ws() as host:
            await ws_send(host, type="join", id="same-id", group="one")
            await receive_kind(host.recv, "joined")
            await tcp_send(writer, type="join", id="same-id", group="two")
            self.assertEqual("id_in_use", (await receive_kind(lambda: read_tcp(reader), "error"))["reason"])

            await tcp_send(writer, type="join", id="other", group="two")
            await receive_kind(lambda: read_tcp(reader), "joined")
            await ws_send(host, type="offer", to="other", sdp="demo")
            await ws_send(host, type="ping")
            await receive_kind(host.recv, "pong")
            await tcp_send(writer, type="ping")
            async with asyncio.timeout(5):
                self.assertEqual("peers", json.loads(await read_tcp(reader))["type"])
                self.assertEqual("pong", json.loads(await read_tcp(reader))["type"])

    async def test_room_restriction_applies_to_both_transports(self):
        self.relay.allowed_room = "private-room"
        reader, writer = await self.open_tcp()
        async with self.open_ws() as peer:
            await ws_send(peer, type="join", id="ws-client", group="different")
            self.assertEqual("room_not_allowed", (await receive_kind(peer.recv, "error"))["reason"])
            await tcp_send(writer, type="join", id="tcp-client", group="different")
            self.assertEqual("room_not_allowed", (await receive_kind(lambda: read_tcp(reader), "error"))["reason"])
            await tcp_send(writer, type="join", group="private-room")
            self.assertRegex((await receive_kind(lambda: read_tcp(reader), "joined"))["id"], "^RD-[A-Z2-9]{12}$")

    async def test_tcp_enforces_frame_limit(self):
        reader, writer = await self.open_tcp()
        writer.write((MAX_MESSAGE_BYTES + 1).to_bytes(4, "big"))
        await writer.drain()
        self.assertEqual(b"", await asyncio.wait_for(reader.read(), timeout=5))

    async def test_health_endpoint(self):
        reader, writer = await asyncio.open_connection("127.0.0.1", self.ws_port)
        try:
            writer.write(b"GET /healthz HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n")
            await writer.drain()
            reply = await asyncio.wait_for(reader.read(), timeout=5)
            self.assertIn(b"HTTP/1.1 200 OK", reply)
            self.assertTrue(reply.endswith(b"ok\n"))
        finally:
            writer.close()
            await writer.wait_closed()


if __name__ == "__main__":
    unittest.main()
