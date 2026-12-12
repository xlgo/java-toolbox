"""WebSocket and TCP signaling for Java Toolbox remote desktop."""

from __future__ import annotations

import argparse
import asyncio
import json
import logging
import os
import secrets
import signal
import ssl
from collections.abc import AsyncIterable, Awaitable, Callable
from contextlib import suppress
from dataclasses import dataclass, field
from http import HTTPStatus

from websockets.asyncio.server import ServerConnection, serve
from websockets.exceptions import ConnectionClosed
from websockets.http11 import Request, Response

MAX_MESSAGE_BYTES = 128 * 1024
MAX_PENDING_SENDS = 16
TCP_IDLE_TIMEOUT = 65
SESSION_ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
FORWARDED_TYPES = {"offer", "answer", "ice", "msg"}
LOGGER = logging.getLogger("desktop_signal_server")


def encode_message(message: dict) -> str:
    return json.dumps(message, separators=(",", ":"), allow_nan=False)


def invalid_constant(value: str) -> None:
    raise ValueError(f"Invalid JSON constant {value}")


@dataclass(eq=False)
class Peer:
    send: Callable[[str], Awaitable[None]]
    close: Callable[[], Awaitable[None]]
    outbox: asyncio.Queue[str] = field(default_factory=lambda: asyncio.Queue(MAX_PENDING_SENDS))
    ident: str | None = None
    group: str = ""
    name: str = ""
    closing: asyncio.Task[None] | None = None

    def enqueue(self, message: str) -> None:
        if self.closing is not None:
            return
        try:
            self.outbox.put_nowait(message)
        except asyncio.QueueFull:
            self.closing = asyncio.create_task(self.close())

    async def write_messages(self) -> None:
        try:
            while True:
                await self.send(await self.outbox.get())
        except (ConnectionClosed, OSError):
            await self.close()


class SignalRelay:
    def __init__(self, max_connections: int = 128, allowed_room: str | None = None) -> None:
        self.max_connections = max_connections
        self.allowed_room = allowed_room
        self.connections: set[Peer] = set()
        self.members: dict[str, Peer] = {}

    async def websocket(self, connection: ServerConnection) -> None:
        await self.handle(
            connection,
            Peer(connection.send, lambda: connection.close(code=1013)),
        )

    async def tcp(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        async def messages() -> AsyncIterable[str]:
            while True:
                async with asyncio.timeout(TCP_IDLE_TIMEOUT):
                    size = int.from_bytes(await reader.readexactly(4), "big")
                    if not 0 < size <= MAX_MESSAGE_BYTES:
                        raise ValueError("Invalid TCP frame size")
                    data = await reader.readexactly(size)
                yield data.decode("utf-8")

        async def send(message: str) -> None:
            data = message.encode("utf-8")
            if len(data) > MAX_MESSAGE_BYTES:
                await close()
                return
            writer.write(len(data).to_bytes(4, "big") + data)
            await writer.drain()

        async def close() -> None:
            if writer.is_closing():
                return
            writer.close()
            try:
                await asyncio.wait_for(writer.wait_closed(), timeout=3)
            except TimeoutError:
                writer.transport.abort()
            except OSError:
                pass

        try:
            await self.handle(messages(), Peer(send, close))
        finally:
            await close()

    async def handle(self, messages: AsyncIterable[str], peer: Peer) -> None:
        if len(self.connections) >= self.max_connections:
            await peer.close()
            return
        self.connections.add(peer)
        writer = asyncio.create_task(peer.write_messages())
        try:
            async for raw in messages:
                self.receive(peer, raw)
        except (ConnectionClosed, asyncio.IncompleteReadError, OSError, ValueError):
            pass
        finally:
            self.connections.remove(peer)
            if peer.ident is not None:
                del self.members[peer.ident]
                self.broadcast_members(peer.group)
            writer.cancel()
            await asyncio.gather(writer, return_exceptions=True)
            if peer.closing is not None:
                await peer.closing

    async def close_clients(self) -> None:
        await asyncio.gather(*(peer.close() for peer in tuple(self.connections)))

    def receive(self, peer: Peer, raw: str | bytes) -> None:
        if not isinstance(raw, str) or peer.closing is not None:
            return
        try:
            frame = json.loads(raw, parse_constant=invalid_constant)
        except (ValueError, RecursionError):
            return
        if not isinstance(frame, dict):
            return
        kind = frame.get("type")
        if kind == "join":
            self.join(peer, frame)
        elif kind == "ping":
            peer.enqueue('{"type":"pong"}')
        elif isinstance(kind, str) and kind in FORWARDED_TYPES:
            self.forward(peer, frame)

    def join(self, peer: Peer, frame: dict) -> None:
        ident, group, name = (frame.get(key) for key in ("id", "group", "name"))
        if any(value is not None and not isinstance(value, str) for value in (ident, group, name)):
            return
        ident = (ident or "").strip() or "RD-" + "".join(
            secrets.choice(SESSION_ALPHABET) for _ in range(12)
        )
        group = group if group and group.strip() else "default"
        name = name or ""
        reason = None
        if len(ident) > 128 or len(group) > 128 or len(name) > 128:
            reason = "invalid_identity"
        elif self.allowed_room is not None and group != self.allowed_room:
            reason = "room_not_allowed"
        elif ident in self.members and self.members[ident] is not peer:
            reason = "id_in_use"
        if reason:
            peer.enqueue(encode_message({"type": "error", "reason": reason}))
            return

        room_peers = [member for member in self.members_in(group) if member is not peer]
        snapshot = self.member_snapshot(room_peers, {"id": ident, "name": name})
        if len(snapshot) > MAX_MESSAGE_BYTES:
            peer.enqueue('{"type":"error","reason":"room_full"}')
            return
        previous_group = peer.group
        if peer.ident is not None and peer.ident != ident:
            del self.members[peer.ident]
        peer.ident, peer.group, peer.name = ident, group, name
        self.members[ident] = peer
        peer.enqueue(encode_message({"type": "joined", "id": ident, "group": group}))
        if previous_group and previous_group != group:
            self.broadcast_members(previous_group)
        for member in (*room_peers, peer):
            member.enqueue(snapshot)

    def members_in(self, group: str) -> list[Peer]:
        return [peer for peer in self.members.values() if peer.group == group]

    @staticmethod
    def member_snapshot(peers: list[Peer], extra: dict | None = None) -> str:
        members = [{"id": peer.ident, "name": peer.name} for peer in peers]
        if extra is not None:
            members.append(extra)
        return encode_message({"type": "peers", "peers": members})

    def broadcast_members(self, group: str) -> None:
        room_members = self.members_in(group)
        message = self.member_snapshot(room_members)
        for peer in room_members:
            peer.enqueue(message)

    def forward(self, sender: Peer, frame: dict) -> None:
        target_id = frame.get("to")
        if (sender.ident is None or not isinstance(target_id, str)
                or frame.get("from") not in (None, sender.ident)):
            return
        target = self.members.get(target_id)
        if target is None or target.group != sender.group:
            return
        if frame["type"] == "msg":
            data = frame.get("msg")
            if data is None:
                data = frame.get("data")
            if not isinstance(data, str):
                return
            forwarded = {"type": "msg", "from": sender.ident, "msg": data, "data": data}
        else:
            forwarded = {**frame, "from": sender.ident}
        try:
            message = encode_message(forwarded)
        except (ValueError, RecursionError):
            return
        if len(message) <= MAX_MESSAGE_BYTES:
            target.enqueue(message)


def healthcheck(connection: ServerConnection, request: Request) -> Response | None:
    if request.path == "/healthz":
        return connection.respond(HTTPStatus.OK, "ok\n")
    return None


async def run_server(args: argparse.Namespace, ssl_context: ssl.SSLContext | None) -> None:
    relay = SignalRelay(args.max_connections, args.room)
    stopped = asyncio.Event()
    loop = asyncio.get_running_loop()
    with suppress(NotImplementedError):
        loop.add_signal_handler(signal.SIGTERM, stopped.set)

    async with serve(
        relay.websocket,
        args.host,
        args.ws_port,
        ssl=ssl_context,
        process_request=healthcheck,
        origins=[None],
        compression=None,
        max_size=MAX_MESSAGE_BYTES,
        max_queue=8,
        close_timeout=3,
    ) as websocket_server:
        async with await asyncio.start_server(
            relay.tcp,
            args.host,
            args.tcp_port,
            ssl=ssl_context,
            ssl_handshake_timeout=10 if ssl_context else None,
            ssl_shutdown_timeout=3 if ssl_context else None,
        ) as tcp_server:
            LOGGER.info(
                "WebSocket port %d, TCP port %d, bind %s (%s)",
                args.ws_port, args.tcp_port, args.host, "TLS" if ssl_context else "plain TCP",
            )
            try:
                await stopped.wait()
            finally:
                websocket_server.close()
                tcp_server.close()
                await relay.close_clients()


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--host", default="127.0.0.1", help="Bind address (default: 127.0.0.1)")
    parser.add_argument("--ws-port", type=int, default=21701, help="WebSocket port (default: 21701)")
    parser.add_argument("--tcp-port", type=int, default=21702, help="Raw TCP port (default: 21702)")
    parser.add_argument("--max-connections", type=int, default=128, help="Combined connection limit (default: 128)")
    parser.add_argument("--tls-cert", help="PEM certificate chain for both listeners")
    parser.add_argument("--tls-key", help="PEM private key for both listeners")
    args = parser.parse_args()
    args.room = os.environ.get("TOOLBOX_SIGNAL_ROOM") or None
    if not (1 <= args.ws_port <= 65535 and 1 <= args.tcp_port <= 65535):
        parser.error("ports must be between 1 and 65535")
    if args.ws_port == args.tcp_port:
        parser.error("--ws-port and --tcp-port must be different")
    if args.max_connections <= 0:
        parser.error("--max-connections must be positive")
    if args.room is not None and (not args.room.strip() or len(args.room) > 128):
        parser.error("TOOLBOX_SIGNAL_ROOM must be a nonempty room name of at most 128 characters")
    if bool(args.tls_cert) != bool(args.tls_key):
        parser.error("--tls-cert and --tls-key must be supplied together")

    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
    try:
        ssl_context = None
        if args.tls_cert:
            ssl_context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
            ssl_context.minimum_version = ssl.TLSVersion.TLSv1_2
            ssl_context.load_cert_chain(args.tls_cert, args.tls_key)
        asyncio.run(run_server(args, ssl_context))
    except KeyboardInterrupt:
        pass
    except OSError as exc:
        parser.exit(1, f"desktop signal server: {exc}\n")


if __name__ == "__main__":
    main()
