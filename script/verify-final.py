"""Verify final-project authorization, PostgreSQL-backed Admin and SMTP on a seeded test server."""

import argparse
from concurrent.futures import ThreadPoolExecutor
from contextlib import ExitStack, closing
from email import policy
from email.parser import BytesParser
import json
import os
import queue
import secrets
import socket
from socketserver import StreamRequestHandler, ThreadingTCPServer
import threading
import time
from uuid import uuid4


def exchange(stream, operation, **fields):
    stream.write((json.dumps(dict(type=operation, **fields)) + "\n").encode())
    stream.flush()
    return json.loads(stream.readline())


def raw(port, operation, **fields):
    with socket.create_connection(("127.0.0.1", port), timeout=16) as connection, connection.makefile("rwb") as stream:
        return exchange(stream, operation, **fields)


class Session:
    def __init__(self, port, username, password):
        self.port = port
        self.connection = socket.create_connection(("127.0.0.1", port), timeout=10)
        self.stream = self.connection.makefile("rwb")
        try:
            login = exchange(self.stream, "LOGIN", username=username, password=password, launchId=str(uuid4()))
            assert login["ok"], login
            self.account = login["user"]
            self.login_id = login["loginHistoryId"]
            self.token = login["sessionToken"]
            assert exchange(self.stream, "ATTACH_PRESENCE", sessionToken=self.token)["ok"]
            self.stop = threading.Event()
            self.worker = threading.Thread(target=self.heartbeat, daemon=True)
            self.worker.start()
        except Exception:
            self.stream.close()
            self.connection.close()
            raise

    def heartbeat(self):
        while not self.stop.wait(4):
            try:
                if not exchange(self.stream, "HEARTBEAT")["ok"]:
                    break
            except (OSError, ValueError):
                break

    def close(self):
        self.stop.set()
        self.connection.shutdown(socket.SHUT_RDWR)
        self.worker.join(timeout=2)
        self.stream.close()
        self.connection.close()

    def call(self, operation, expected=None, **fields):
        result = raw(self.port, operation, sessionToken=self.token, **fields)
        assert result["ok"] == (expected is None), (operation, result)
        if expected is not None and expected != "denied":
            assert result.get("errorCode") == expected, (operation, result)
        return result

    def snapshot(self):
        return self.call("ADMIN_SNAPSHOT")["snapshot"]


class MailFixture(StreamRequestHandler):
    def reply(self, text):
        self.wfile.write(text.encode("ascii") + b"\r\n")

    def handle(self):
        self.reply("220 chatproject.test ESMTP")
        for line in self.rfile:
            verb = line.split(maxsplit=1)[0].upper()
            if verb in (b"EHLO", b"HELO"):
                self.reply("250 chatproject.test")
            elif verb == b"DATA":
                self.reply("354 End data with <CR><LF>.<CR><LF>")
                data = bytearray()
                for content in self.rfile:
                    if content == b".\r\n":
                        break
                    data += content[1:] if content.startswith(b"..") else content
                if self.server.reject:
                    self.reply("550 test fixture rejected delivery")
                else:
                    self.server.messages.put(BytesParser(policy=policy.default).parsebytes(data))
                    self.reply("250 delivered")
            elif verb == b"QUIT":
                self.reply("221 Goodbye")
                break
            else:
                self.reply("250 OK")


def account(snapshot, username):
    return next(row for row in snapshot["users"] if row["username"] == username)


def wait_for(description, condition):
    deadline = time.monotonic() + 8
    while time.monotonic() < deadline:
        if condition():
            return
        time.sleep(0.05)
    raise AssertionError(description)


def verify(port, mail_port):
    user_password = os.environ["CHAT_TEST_USER_PASSWORD"]
    admin_password = os.environ["CHAT_TEST_ADMIN_PASSWORD"]
    initial, changed, admin_changed = (secrets.token_urlsafe(15) for _ in range(3))
    suffix = uuid4().hex[:8]
    test_name, added = f"test_{suffix}", f"admin_{suffix}"
    email = f"{test_name}@example.test"

    with ThreadingTCPServer(("127.0.0.1", mail_port), MailFixture) as mail, ExitStack() as sessions:
        mail.messages = queue.Queue()
        mail.reject = False
        mail_thread = threading.Thread(target=mail.serve_forever, daemon=True)
        mail_thread.start()
        sessions.callback(mail.shutdown)

        def connect(username, password):
            return sessions.enter_context(closing(Session(port, username, password)))

        admin = connect("admin", admin_password)
        a = connect("nguyenvanan", user_password)
        b = connect("tranthibich", user_password)
        outsider = connect("lehoangnam", user_password)
        assert raw(port, "ADMIN_SNAPSHOT")["errorCode"] == "UNAUTHENTICATED"
        for operation in ("ADMIN_SNAPSHOT", "ADMIN_ACTIVITY", "ADMIN_ADD_USER", "ADMIN_UPDATE_USER",
                          "ADMIN_LOCK_USER", "ADMIN_SET_PASSWORD", "ADMIN_DELETE_USER", "ADMIN_LOCK_REPORTED_USER"):
            outsider.call(operation, "FORBIDDEN")

        registration = dict(username=test_name, fullName="Final test", email=email, address="Test address",
                            dateOfBirth="2000-03-13", gender="OTHER", password=initial, confirmPassword=initial)
        assert raw(port, "REGISTER", **{**registration, "email": "invalid"})["errorCode"] == "VALIDATION_ERROR"
        assert raw(port, "REGISTER", **registration)["ok"]
        assert raw(port, "REGISTER", **registration)["errorCode"] == "DUPLICATE_USERNAME"
        test_user = connect(test_name, initial)
        test_user.call("UPDATE_PROFILE", "FORBIDDEN", userId=outsider.account["id"], fullName="Wrong actor")
        test_user.call("UPDATE_PROFILE", "FORBIDDEN", role="ADMIN", fullName="Escalation")
        test_user.call("UPDATE_PROFILE", "VALIDATION_ERROR", fullName="Final test", email=email,
                       dateOfBirth="2037-02-30")
        updated = test_user.call("UPDATE_PROFILE", fullName="Final test updated", email=email,
                                 address="Updated test address", gender="FEMALE")["user"]
        assert updated["fullName"] == "Final test updated" and updated["gender"] == "FEMALE"
        test_user.call("CHANGE_PASSWORD", "INVALID_CURRENT_PASSWORD", currentPassword=changed, newPassword=initial,
                       confirmNewPassword=initial)
        test_user.call("CHANGE_PASSWORD", currentPassword=initial, newPassword=changed, confirmNewPassword=changed)
        assert raw(port, "LOGIN", username=test_name, password=initial)["errorCode"] == "INVALID_CREDENTIALS"
        reopened = connect(test_name, changed)
        assert reopened.call("GET_PROFILE")["user"]["address"] == "Updated test address"
        print("PASS User 1, 2, 4, 5: invalid data, duplicate, authenticated profile, password and re-login")

        mail.reject = True
        assert raw(port, "FORGOT_PASSWORD", email=email)["errorCode"] == "MAIL_DELIVERY_FAILED"
        assert connect(test_name, changed).call("GET_PROFILE")["ok"]
        mail.reject = False
        assert raw(port, "FORGOT_PASSWORD", email=email)["ok"]
        message = mail.messages.get(timeout=5)
        assert message["To"].addresses[0].addr_spec == email
        temporary = next(line.split(": ", 1)[1] for line in message.get_body().get_content().splitlines()
                         if line.startswith("Mật khẩu tạm thời mới của bạn là: "))
        assert temporary != changed and len(temporary) == 12
        assert raw(port, "LOGIN", username=test_name, password=changed)["errorCode"] == "INVALID_CREDENTIALS"
        assert connect(test_name, temporary).call("GET_PROFILE")["ok"]
        print("PASS User 3: SMTP delivery, random password login and failed-delivery rollback")

        cursor = b.call("WAIT_DIRECT_ACTIVITY")["revision"]
        content = "report evidence " + suffix
        with ThreadPoolExecutor(max_workers=1) as pool:
            event = pool.submit(b.call, "WAIT_DIRECT_ACTIVITY", revision=cursor)
            saved = a.call("SEND_DIRECT_MESSAGE", receiverUsername=b.account["username"], content=content,
                           requestId=str(uuid4()))["message"]
            assert event.result(timeout=5)["revision"] > cursor
        outsider.call("REPORT_SPAM", "denied", peerUsername=a.account["username"], messageId=saved["id"],
                      reason="Cannot see this message")
        b.call("REPORT_SPAM", "denied", peerUsername=a.account["username"], messageId=saved["id"], reason="")
        report_id = b.call("REPORT_SPAM", peerUsername=a.account["username"], messageId=saved["id"],
                           reason="Test moderation")["reportId"]
        initial_view = admin.snapshot()
        record = next(row for row in initial_view["reports"] if row["id"] == report_id)
        assert record["message_snapshot"] == content and record["reporter_id"] == b.account["id"]
        assert account(initial_view, a.account["username"])["online"]
        admin.call("ADMIN_LOCK_REPORTED_USER", reportId=report_id, locked=True)
        a.call("LIST_FRIENDS", "UNAUTHENTICATED")
        locked_view = admin.snapshot()
        locked_account = account(locked_view, a.account["username"])
        assert locked_account["is_locked"] and not locked_account["online"]
        assert next(row for row in locked_view["reports"] if row["id"] == report_id)["status"] == "RESOLVED"
        assert next(row for row in locked_view["logins"] if row["id"] == a.login_id)["logout_at"]
        assert raw(port, "LOGIN", username=a.account["username"], password=user_password)["errorCode"] == "ACCOUNT_LOCKED"
        admin.call("ADMIN_LOCK_USER", userId=a.account["id"], locked=False)
        assert connect(a.account["username"], user_password).call("GET_PROFILE")["ok"]
        print("PASS User 10, 11a and Admin 4: real-time event, scoped report, database snapshot and session revocation")

        admin.call("ADMIN_LOCK_USER", "denied", userId=admin.account["id"], locked=True)
        admin_row = admin.call("ADMIN_ADD_USER", **{**registration, "username": added,
                              "email": f"{added}@example.test"})["user"]
        new_user = connect(added, initial)
        targets = {**registration, "userId": admin_row["id"], "username": added + "_renamed",
                   "email": f"{added}@example.test", "fullName": "Admin updated"}
        admin.call("ADMIN_UPDATE_USER", **targets)
        assert new_user.call("GET_PROFILE")["user"]["username"] == added + "_renamed"
        group = new_user.call("CREATE_GROUP", name="Final group " + suffix,
                              usernames=[b.account["username"]], requestId=str(uuid4()))["groupId"]
        added_group = next(row for row in admin.snapshot()["groups"] if row["id"] == group)
        assert added_group["created_by"] == admin_row["id"]
        admin.call("ADMIN_SET_PASSWORD", userId=admin_row["id"], password=admin_changed)
        new_user.call("GET_PROFILE", "UNAUTHENTICATED")
        assert raw(port, "LOGIN", username=added + "_renamed", password=initial)["errorCode"] == "INVALID_CREDENTIALS"
        new_user = connect(added + "_renamed", admin_changed)
        admin.call("ADMIN_DELETE_USER", userId=admin_row["id"])
        new_user.call("PING")
        new_user.call("LIST_GROUPS", "UNAUTHENTICATED")
        snapshot = admin.snapshot()
        assert account(snapshot, added + "_renamed")["deleted"]
        assert any(m["group_id"] == group and m["current_member"] and m["role"] == "ADMIN"
                   and m["user_id"] == b.account["id"] for m in snapshot["members"])
        assert raw(port, "LOGIN", username=added + "_renamed", password=admin_changed)["errorCode"] == "INVALID_CREDENTIALS"
        assert any(row["user_id"] == admin_row["id"] for row in snapshot["logins"])
        print("PASS Admin 1–3: account CRUD, revocation, history, group roster and successor after soft deletion")

        dates = {"from": "2026-03-01", "to": "2026-03-31"}
        rows = admin.call("ADMIN_ACTIVITY", **dates)["rows"]
        assert len(rows) == 7 and any(r["opens"] == 3 and r["direct"] == 2 and r["groups"] == 2 for r in rows)
        admin.call("ADMIN_ACTIVITY", "denied", **{"from": "2026-03-31", "to": "2026-03-01"})
        assert len(snapshot["friendships"]) > 0
        assert any(m["year"] == 2026 and m["month"] == 3 and m["count"] >= 5 for m in snapshot["monthlyActivity"])
        raw(port, "LOGOUT", sessionToken=b.token)
        wait_for("last session not offline after logout", lambda: not account(admin.snapshot(), b.account["username"])["online"])
        print("PASS Admin 5–9 data: historical accounts, friendship rows, period metrics and monthly opens")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, required=True)
    parser.add_argument("--smtp-port", type=int, required=True)
    args = parser.parse_args()
    verify(args.port, args.smtp_port)
