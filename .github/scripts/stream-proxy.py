"""A relay between the emulator and the server of the test streams that tells, for each connection, what it carries.

Usage: stream-proxy.py LISTEN_PORT SERVER_PORT LOG. Every event is a line "time event connection [kind path]" in LOG: opened, request
(kind: list, guide or stream, by its path), closed. A connection that carried a stream request is a stream connection until it closes; the
log is written at the moment of each event, so that two of them held at once are seen whatever the time between two samples.
"""
import asyncio
import sys
import time

LISTEN, SERVER, LOG = int(sys.argv[1]), int(sys.argv[2]), sys.argv[3]
counter = 0
log = open(LOG, "a", buffering=1)


def say(*parts):
    log.write(f"{time.time():.3f} " + " ".join(str(p) for p in parts) + "\n")


def kind_of(path):
    path = path.split("?", 1)[0]
    if path.endswith("/list.m3u") or path.endswith(".m3u"):
        return "list"
    if "guide" in path or path.endswith(".xml"):
        return "guide"
    return "stream"


async def upstream(reader, writer, number):
    """Client to server: relays, and reads the request lines (GET only, no body)."""
    pending = b""
    try:
        while data := await reader.read(65536):
            pending += data
            while b"\r\n\r\n" in pending:
                head, pending = pending.split(b"\r\n\r\n", 1)
                first = head.split(b"\r\n", 1)[0].decode("latin-1").split()
                if len(first) >= 2:
                    say("request", number, kind_of(first[1]), first[1])
            writer.write(data)
            await writer.drain()
    except (ConnectionError, asyncio.CancelledError):
        pass
    finally:
        writer.close()


async def downstream(reader, writer):
    try:
        while data := await reader.read(65536):
            writer.write(data)
            await writer.drain()
    except (ConnectionError, asyncio.CancelledError):
        pass
    finally:
        writer.close()


async def handle(client_reader, client_writer):
    global counter
    counter += 1
    number = counter
    say("opened", number)
    try:
        server_reader, server_writer = await asyncio.open_connection("127.0.0.1", SERVER)
    except OSError:
        client_writer.close()
        say("closed", number)
        return
    up = asyncio.ensure_future(upstream(client_reader, server_writer, number))
    down = asyncio.ensure_future(downstream(server_reader, client_writer))
    # Whichever side ends first ends the connection, as a client that closes would.
    await asyncio.wait([up, down], return_when=asyncio.FIRST_COMPLETED)
    for task in (up, down):
        task.cancel()
    client_writer.close()
    server_writer.close()
    say("closed", number)


async def main():
    server = await asyncio.start_server(handle, "127.0.0.1", LISTEN)
    async with server:
        await server.serve_forever()


asyncio.run(main())
