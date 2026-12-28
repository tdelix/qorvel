"""A relay between the emulator and the server of the test streams that tells, for each connection, what it carries.

Usage: stream-proxy.py LISTEN_PORT SERVER_PORT LOG. Every event is a line "time event connection [kind path]" in LOG: opened, request
(kind: list, guide, panel or stream, by its path), closed. A connection that carried a stream request is a stream connection until it closes; the
log is written at the moment of each event, so that two of them held at once are seen whatever the time between two samples.

It answers three addresses itself: /phone.m3u, the list try-mobile.m3u beside this file, whose channels play the streams of the server,
/phone-long.m3u, the same with streams that play on for minutes instead of ending after seconds, and /guide.xml, the programmes of its first two channels around now, one of them without a title. It is a
panel too, for the movies: /player_api.php, one channel and one movie, which play the TS stream and the MKV file of the server. While a file named "hold-list" is beside
LOG, the list is not answered: a provider that is slow.
"""
import asyncio
import datetime
import json
import pathlib
import sys
import time
import urllib.parse

LISTEN, SERVER, LOG = int(sys.argv[1]), int(sys.argv[2]), sys.argv[3]
# Minutes from the import of the guide to the programme that is to be told: time enough to set its reminder, then to watch something else.
REMINDED = 6
HOLD = pathlib.Path(LOG).with_name("hold-list")
counter = 0
log = open(LOG, "a", buffering=1)


def say(*parts):
    log.write(f"{time.time():.3f} " + " ".join(str(p) for p in parts) + "\n")


def kind_of(path):
    path = path.split("?", 1)[0]
    if path == "/player_api.php":
        return "panel"
    if path.endswith("/list.m3u") or path.endswith(".m3u"):
        return "list"
    if "guide" in path or path.endswith(".xml"):
        return "guide"
    return "stream"


# What the panel answers to each action. The movie is said to last what the file does, or the app would take it for something else.
PANEL = {
    None: {"user_info": {"auth": 1, "status": "Active", "allowed_output_formats": ["ts"]}, "server_info": {}},
    "get_live_categories": [{"category_id": "1", "category_name": "FR| Information"}],
    "get_live_streams": [{"stream_id": 7, "name": "FR: Antenne Rouge", "category_id": "1"}],
    "get_vod_categories": [{"category_id": "21", "category_name": "Aventure"}],
    "get_vod_streams": [{"stream_id": 2001, "name": "La Route Rouge", "category_id": "21", "container_extension": "mkv"}],
    "get_vod_info": {"info": {"plot": "Une histoire inventée.", "duration_secs": 12}, "movie_data": {"stream_id": 2001, "container_extension": "mkv"}},
}


def served(path):
    """The address of the server for that of the panel."""
    if path.startswith("/live/"):
        return "/streams/ts-red.ts"
    if path.startswith("/movie/"):
        return "/streams/mkv-red.mkv"
    return path


def own_answer(path, head):
    """The body of the addresses answered here, None for those of the server."""
    if path in ("/phone.m3u", "/phone-long.m3u"):
        host = next(line.split(b":", 1)[1].strip() for line in head.split(b"\r\n") if line.lower().startswith(b"host:")).decode()
        channels = pathlib.Path(__file__).with_name("try-mobile.m3u").read_text("utf-8").replace("@SERVER@", f"http://{host}")
        if path == "/phone-long.m3u":
            channels = channels.replace("/streams/hls-blue/", "/streams/long/hls/").replace("/streams/ts-red.ts", "/streams/long/ts-long.ts")
        return channels
    if path.split("?", 1)[0] == "/player_api.php":
        action = urllib.parse.parse_qs(urllib.parse.urlsplit(path).query).get("action", [None])[0]
        return json.dumps(PANEL.get(action, []))
    if path == "/guide.xml":
        now = datetime.datetime.now(datetime.timezone.utc)
        at = lambda minutes: (now + datetime.timedelta(minutes=minutes)).strftime("%Y%m%d%H%M%S +0000")
        shown = [("un.fr", -90, -30, "Le film de midi"), ("un.fr", -30, 60, "Un magazine dont le titre est bien plus long que la ligne du téléphone"),
                 ("un.fr", 60, 120, ""), ("deux.fr", -30, REMINDED, "Journal des régions"), ("deux.fr", REMINDED, 90, "Soirée des territoires")]
        rows = "".join(f'<programme channel="{c}" start="{at(a)}" stop="{at(b)}"><title lang="fr">{t}</title></programme>' for c, a, b, t in shown)
        return f'<?xml version="1.0" encoding="UTF-8"?><tv><channel id="un.fr"/><channel id="deux.fr"/>{rows}</tv>'
    return None


async def upstream(reader, writer, client, number):
    """Client to server: relays, and reads the request lines (GET only, no body)."""
    pending = b""
    try:
        while data := await reader.read(65536):
            pending += data
            while b"\r\n\r\n" in pending:
                head, pending = pending.split(b"\r\n\r\n", 1)
                first = head.split(b"\r\n", 1)[0].decode("latin-1").split()
                if len(first) >= 2:
                    # The credentials of an address of the panel are made up, and left out all the same.
                    say("request", number, kind_of(first[1]), first[1] if first[1] == served(first[1]) else served(first[1]) + "?panel")
                    while kind_of(first[1]) == "list" and HOLD.exists():
                        # Nothing else reads it meanwhile: that the app gave it up is to be told at once.
                        if reader.at_eof() or reader.exception():
                            return
                        await asyncio.sleep(0.1)
                    if (body := own_answer(first[1], head)) is not None:
                        data = body.encode()
                        client.write(b"HTTP/1.1 200 OK\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: %d\r\n\r\n" % len(data) + data)
                        await client.drain()
                        continue
                if len(first) >= 2 and served(first[1]) != first[1]:
                    head = head.replace(first[1].encode("latin-1"), served(first[1]).encode(), 1)
                writer.write(head + b"\r\n\r\n")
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
    up = asyncio.ensure_future(upstream(client_reader, server_writer, client_writer, number))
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
