"""Exercise Version 2 TCP against a fresh, isolated 02_seed.sql test database."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from contextlib import ExitStack
import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import socket
import time
import uuid


class Client:
    def __init__(self, port, username, password="UserDemo#2026"):
        self.port = port
        self.username = username
        self.connection = socket.create_connection(("127.0.0.1", port), timeout=5)
        self.lines = self.connection.makefile("rwb")
        result = exchange(self.lines, "LOGIN", username=username, password=password)
        assert result["ok"], result
        self.token = result["sessionToken"]
        assert exchange(self.lines, "ATTACH_PRESENCE", sessionToken=self.token)["ok"]

    def __enter__(self):
        return self

    def __exit__(self, *_):
        self.lines.close()
        self.connection.close()

    def call(self, operation, allow=True, **fields):
        # Keep the authenticated connection alive independently of short-lived commands.
        assert exchange(self.lines, "HEARTBEAT")["ok"]
        result = raw(self.port, operation, sessionToken=self.token, **fields)
        assert result["ok"] == allow, (self.username, operation, result)
        return result

    def friends(self):
        return {row["username"]: row["online"] for row in self.call("LIST_FRIENDS")["people"]}

    def people(self, term):
        return {row["username"] for row in self.call("SEARCH_PEOPLE", query=term)["people"]}

    def history(self, peer):
        return self.call("GET_DIRECT_MESSAGES", peerUsername=peer)["messages"]

    def pending(self, sender):
        return next(row["id"] for row in self.call("LIST_FRIEND_REQUESTS")["requests"] if row["username"] == sender)


def exchange(lines, operation, **fields):
    lines.write((json.dumps({"type": operation, **fields}) + "\n").encode("utf-8"))
    lines.flush()
    return json.loads(lines.readline())


def raw(port, operation, **fields):
    with socket.create_connection(("127.0.0.1", port), timeout=25) as conn, conn.makefile("rwb") as lines:
        return exchange(lines, operation, **fields)


def fresh_id():
    return str(uuid.uuid4())


def check(port, llm):
    a_name, b_name, c_name, d_name = "nguyenvanan", "tranthibich", "lehoangnam", "vuthithao"
    marker = "version2-" + fresh_id()
    assert raw(port, "PING")["ok"]
    assert not raw(port, "LOGIN", username=a_name, password="invalid")["ok"]
    assert not raw(port, "LOGIN", username="phamminhchau", password="UserDemo#2026")["ok"]
    assert not raw(port, "LIST_FRIENDS", username=a_name)["ok"]
    with ExitStack() as sessions:
        a = sessions.enter_context(Client(port, a_name))
        assert not a.friends()[b_name]
        base = {"receiverUsername": b_name, "content": marker, "requestId": fresh_id()}
        spoof = a.call("SEND_DIRECT_MESSAGE", allow=False, senderUsername=c_name, **base)
        assert spoof["errorCode"] == "FORBIDDEN"
        first = a.call("SEND_DIRECT_MESSAGE", **base)["message"]
        assert first["senderUsername"] == a_name
        assert a.call("SEND_DIRECT_MESSAGE", **base)["message"]["id"] == first["id"]

        b = sessions.enter_context(Client(port, b_name))
        c = sessions.enter_context(Client(port, c_name))
        d = sessions.enter_context(Client(port, d_name))
        assert a.friends()[b_name]
        assert sum(row["id"] == first["id"] for row in b.history(a_name)) == 1
        assert b_name in a.people("Trần Thị Bích")
        assert b_name in a.people("@TRANThibich")

        with ThreadPoolExecutor() as pool:
            invite_a = pool.submit(raw, port, "SEND_FRIEND_REQUEST", sessionToken=a.token, peerUsername=d_name)
            invite_d = pool.submit(raw, port, "SEND_FRIEND_REQUEST", sessionToken=d.token, peerUsername=a_name)
            success_a, success_d = invite_a.result()["ok"], invite_d.result()["ok"]
        assert success_a != success_d
        actor, sender = (d, a) if success_a else (a, d)
        request = actor.pending(sender.username)
        assert not c.call("RESPOND_FRIEND_REQUEST", requestId=request, decision="ACCEPTED")["changed"]
        assert actor.call("RESPOND_FRIEND_REQUEST", requestId=request, decision="ACCEPTED")["changed"]
        assert not actor.call("RESPOND_FRIEND_REQUEST", requestId=request, decision="ACCEPTED")["changed"]
        assert d_name in a.friends() and a_name in d.friends()
        assert a.call("UNFRIEND", peerUsername=d_name)["changed"]
        assert not a.call("UNFRIEND", peerUsername=d_name)["changed"]
        with Client(port, a_name) as reopened:
            assert d_name not in reopened.friends()
        assert a_name not in d.friends()

        c.call("SEND_FRIEND_REQUEST", peerUsername="caothevinh")
        with Client(port, "caothevinh") as target:
            request = target.pending(c_name)
            target.call("RESPOND_FRIEND_REQUEST", requestId=request, decision="REJECTED")
            assert c_name not in target.friends()
            c.call("SEND_FRIEND_REQUEST", peerUsername=target.username)
            target.call("BLOCK_USER", peerUsername=c_name)
            assert all(row["username"] != c_name for row in target.call("LIST_FRIEND_REQUESTS")["requests"])
            assert target.username not in c.people(target.username) and c_name not in target.people(c_name)
            target.call("SEND_FRIEND_REQUEST", allow=False, peerUsername=c_name)
            c.call("SEND_FRIEND_REQUEST", allow=False, peerUsername=target.username)
        a.call("SEND_FRIEND_REQUEST", allow=False, peerUsername=a_name)
        a.call("SEND_FRIEND_REQUEST", allow=False, peerUsername=b_name)
        a.call("SEND_FRIEND_REQUEST", allow=False, peerUsername="missing_user_v2")
        print("PASS social: authenticated presence, search, concurrent invites, accept, decline, unfriend, block")

        second = a.call("SEND_DIRECT_MESSAGE", **{**base, "requestId": fresh_id()})["message"]
        assert second["id"] != first["id"]
        hidden = a.call("HIDE_DIRECT_MESSAGES", peerUsername=b_name,
                        messageIds=[first["id"], 5], allHistory=False, allow=False)
        assert "ngoài" in hidden["error"]
        assert any(item["id"] == first["id"] for item in a.history(b_name))
        hits = a.call("SEARCH_DIRECT_MESSAGES", peerUsername=b_name, query=marker)["hits"]
        assert {hit["message"]["id"] for hit in hits} == {first["id"], second["id"]}
        a.call("SEND_DIRECT_MESSAGE", receiverUsername=c_name, content=marker, requestId=fresh_id())
        hits = a.call("SEARCH_DIRECT_MESSAGES", query=marker, allHistory=True)["hits"]
        assert {hit["peerUsername"] for hit in hits} == {b_name, c_name}
        assert a.call("HIDE_DIRECT_MESSAGES", peerUsername=b_name, messageIds=[first["id"]])["hidden"] == 1
        assert a.call("HIDE_DIRECT_MESSAGES", peerUsername=b_name, messageIds=[first["id"]])["hidden"] == 0
        a.call("HIDE_DIRECT_MESSAGES", peerUsername=b_name, allHistory=True)
        with Client(port, a_name) as reopened:
            assert reopened.history(b_name) == []
            assert b_name not in {hit["peerUsername"] for hit in
                                  reopened.call("SEARCH_DIRECT_MESSAGES", query=marker, allHistory=True)["hits"]}
        assert {first["id"], second["id"]} <= {row["id"] for row in b.history(a_name)}
        a.call("BLOCK_USER", peerUsername=d_name)
        a.call("BLOCK_USER", peerUsername=b_name)
        assert b_name not in a.friends() and a_name not in b.friends()
        b.call("OPEN_DIRECT", allow=False, peerUsername=a_name)
        assert "chặn" in b.call("SEND_DIRECT_MESSAGE", allow=False, receiverUsername=a_name,
                                 content=marker, requestId=fresh_id())["error"]
        print("PASS direct: offline delivery, idempotency, global search, duplicate content, viewer-only hiding")

        create = {"name": marker, "usernames": [b_name], "requestId": fresh_id()}
        group = a.call("CREATE_GROUP", **create)["groupId"]
        assert a.call("CREATE_GROUP", **create)["groupId"] == group
        a.call("CREATE_GROUP", allow=False, **{**create, "usernames": [], "requestId": fresh_id()})
        a.call("CREATE_GROUP", allow=False, **{**create, "usernames": ["missing_user_v2"], "requestId": fresh_id()})
        a.call("CREATE_GROUP", allow=False, **{**create, "usernames": [b_name, b_name.upper()], "requestId": fresh_id()})
        c.call("GET_GROUP_HISTORY", allow=False, groupId=group)
        c.call("SEND_GROUP_MESSAGE", allow=False, groupId=group, content="outside", requestId=fresh_id())
        b.call("RENAME_GROUP", groupId=group, name=marker + " renamed")
        b.call("PROMOTE_GROUP_MEMBER", allow=False, groupId=group, peerUsername=b_name)
        b.call("CHANGE_GROUP_MEMBERSHIP", allow=False, groupId=group, action="REMOVE", usernames=[a_name])
        a.call("CHANGE_GROUP_MEMBERSHIP", allow=False, groupId=group, action="REMOVE", usernames=[a_name])
        b.call("CHANGE_GROUP_MEMBERSHIP", groupId=group, action="ADD", usernames=[c_name])
        b.call("CHANGE_GROUP_MEMBERSHIP", allow=False, groupId=group, action="ADD", usernames=[c_name])
        a.call("PROMOTE_GROUP_MEMBER", groupId=group, peerUsername=b_name)
        b.call("CHANGE_GROUP_MEMBERSHIP", groupId=group, action="REMOVE", usernames=[c_name])
        c.call("GET_GROUP_HISTORY", allow=False, groupId=group)
        b.call("CHANGE_GROUP_MEMBERSHIP", groupId=group, action="ADD", usernames=[c_name])
        message = {"groupId": group, "content": marker, "requestId": fresh_id()}
        saved = b.call("SEND_GROUP_MESSAGE", **message)["messageId"]
        assert b.call("SEND_GROUP_MESSAGE", **message)["messageId"] == saved
        snapshot = a.call("GET_GROUP_HISTORY", groupId=group)["snapshot"]
        assert snapshot["group"]["name"].endswith(" renamed")
        assert next(row for row in snapshot["members"] if row["username"] == b_name)["role"] == "ADMIN"
        assert next(row for row in snapshot["members"] if row["username"] == c_name)["role"] == "MEMBER"
        assert sum(row["id"] == saved for row in snapshot["messages"]) == 1
        print("PASS groups: create/retry, role enforcement, rename, add, remove, rejoin, send, persisted history")

    if llm != "skip":
        check_llm(port, llm)


def check_llm(port, mode):
    with Client(port, "nguyenvanan") as client:
        if mode == "unset":
            client.call("COMPOSE_SUGGESTION", allow=False, content="selected only", mode="REWRITE")
            print("PASS LLM: missing configuration")
        elif mode == "fixture":
            suggestion = client.call("COMPOSE_SUGGESTION", content="selected only", mode="REWRITE")["suggestion"]
            assert suggestion == "fixture: selected only"
            assert "HTTP 429" in client.call("COMPOSE_SUGGESTION", allow=False, content="test HTTP", mode="SUGGEST")["error"]
            timeout = client.call("COMPOSE_SUGGESTION", allow=False, content="test timeout", mode="SUGGEST")
            assert "quá chậm" in timeout["error"]
            print("PASS LLM: local HTTP fixture, HTTP error and provider timeout")
        elif mode == "real":
            suggestion = client.call("COMPOSE_SUGGESTION", mode="SUGGEST",
                                     content="Write one short sentence thanking someone for testing the chat app.")["suggestion"]
            assert suggestion.strip() and not suggestion.startswith("fixture:")
            print("PASS LLM: real provider returned a nonempty suggestion")


class LlmFixture(BaseHTTPRequestHandler):
    def do_POST(self):
        request = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        messages = request["messages"]
        assert request["model"] == "verify-v2"
        assert len(messages) == 2 and messages[1]["role"] == "user"
        text = messages[1]["content"]
        if text == "test timeout":
            time.sleep(20)
            return
        if text == "test HTTP":
            self.send_error(429)
            return
        payload = json.dumps({"choices": [{"message": {"content": "fixture: " + text}}]}).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, required=True)
    parser.add_argument("--llm", choices=("unset", "fixture", "real", "skip"), default="unset")
    parser.add_argument("--only-llm", action="store_true")
    parser.add_argument("--serve-llm-fixture", action="store_true")
    args = parser.parse_args()
    if args.serve_llm_fixture:
        with ThreadingHTTPServer(("127.0.0.1", args.port), LlmFixture) as server:
            server.serve_forever()
    elif args.only_llm:
        check_llm(args.port, args.llm)
    else:
        check(args.port, args.llm)
