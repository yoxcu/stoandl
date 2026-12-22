"""
stoandl extension helper (Python) — a thin wrapper over the stdio JSON-RPC protocol stoandl speaks to
its extensions. Copy this next to your extension and import it; see findphone.py for a worked example
and ../../docs/extensions.md for the full contract.

An extension is a child process stoandl spawns. It reads requests/notifications on stdin and writes on
stdout (one JSON object per line). NEVER print to stdout yourself — use ext.log() (which writes to
stderr, folded into stoandl's log). stdout is the wire; a stray print corrupts it.
"""
import sys
import json
import uuid
import itertools
import threading

# Namespace for turning a human-friendly replace_id string into a stable UUID.
_NS = uuid.uuid5(uuid.NAMESPACE_URL, "stoandl-ext")


# --- AppMessage value tags (for send_app_message). JSON has one number type but the watchapp's
# --- dict_read_uint8 / dict_read_int distinguish width, so each value carries its Pebble type. ---
def u8(v):    return {"t": "uint8", "v": int(v)}
def u16(v):   return {"t": "uint16", "v": int(v)}
def u32(v):   return {"t": "uint", "v": int(v)}
def i8(v):    return {"t": "int8", "v": int(v)}
def i16(v):   return {"t": "int16", "v": int(v)}
def i32(v):   return {"t": "int", "v": int(v)}
def cstr(v):  return {"t": "cstring", "v": str(v)}
def blob(b):  import base64; return {"t": "bytes", "v": base64.b64encode(bytes(b)).decode()}


class Extension:
    def __init__(self):
        self._ids = itertools.count(1)
        self._out_lock = threading.Lock()
        self._pending = {}            # request id -> callback(result_dict)
        self._want_err = set()        # request ids whose callback also gets {"error": {...}}
        # Populated from the initialize handshake:
        self.config = {}             # your extension.<name>.<key> settings
        self.granted = []            # capabilities the user granted (e.g. ["notify"])
        self.watch = {}              # {"connected": bool, ...}
        # Optional handlers — assign before calling run():
        self.on_initialize = None     # ()                  -> called once, after the handshake
        self.on_watch_connected = None  # ()                -> a watch (re)connected; re-arm here
        self.on_action = None         # (item_id, action)   -> a named action was chosen
        self.on_reply = None          # (item_id, text)     -> a (canned/dictated) reply was sent
        self.on_dismiss = None        # (item_id)           -> the notification was dismissed
        self.on_displayed = None      # (item_id)           -> the watch opened it in its window (the host's
                                      #                        notification.window_state, PebbleOS 4.40+)
        self.on_app_message = None    # (uuid, txn, data)   -> a watchapp sent an AppMessage; data is
                                      #                        {int_key: value} (already untagged)

    # ---- outgoing -------------------------------------------------------------------------------

    def _send(self, obj):
        with self._out_lock:
            sys.stdout.write(json.dumps(obj) + "\n")
            sys.stdout.flush()

    def log(self, message):
        sys.stderr.write(str(message) + "\n")
        sys.stderr.flush()

    def notify(self, title, body="", app_name=None, subtitle=None, actions=None,
               canned_replies=None, allow_voice=False, ext_token=None,
               icon=None, color=None, vibe=None, on_item=None, replace_id=None,
               urgent=False, sender=None):
        """Push a notification to the watch.

        actions: list of (action_id, label) tuples — each becomes a menu item; the chosen one comes
                 back via on_action(item_id, action_id).
        canned_replies: list of strings — adds a Reply menu; the chosen/dictated text comes back via
                 on_reply(item_id, text).
        on_item: optional callback(item_id) invoked with the watch item id once the watch accepts it
                 (None if the app was muted or no watch is connected). Use it to correlate replies.
        replace_id: an optional stable string. A re-send with it is the same watch notification
                 (across daemon restarts too) instead of a duplicate — use it for a persistent/standing
                 notification like find-my-phone. It can't change one the watch still has: the watch
                 keeps the old text and only closes its popup.
        urgent: sent even while the host's notification.only_when_locked holds notifications back
                 (e.g. an answer to something the user just asked from the wrist).
        sender: what the watch's notification history groups by (PebbleOS 4.39+), typically the
                 conversation (a group chat's name); None groups by title.
        """
        rid = next(self._ids)
        params = {"title": title, "body": body}
        if replace_id:
            params["itemId"] = str(uuid.uuid5(_NS, replace_id))
        if app_name:
            params["appName"] = app_name
        if subtitle:
            params["subtitle"] = subtitle
        if sender:
            params["sender"] = sender
        if ext_token:
            params["extToken"] = ext_token
        if icon:
            params["iconCode"] = icon
        if color:
            params["color"] = color
        if vibe:
            params["vibe"] = vibe
        if urgent:
            params["urgent"] = True
        if actions:
            params["actions"] = [{"id": a[0], "label": a[1]} for a in actions]
        if canned_replies:
            params["reply"] = {"cannedReplies": list(canned_replies), "allowVoice": allow_voice}
        if on_item:
            self._pending[rid] = lambda res: on_item(res.get("itemId"))
        self._send({"jsonrpc": "2.0", "id": rid, "method": "notify", "params": params})

    def close(self, item_id):
        """Clear a notification from the watch (e.g. the message was read elsewhere)."""
        self._send({"jsonrpc": "2.0", "method": "closeNotification", "params": {"itemId": item_id}})

    # ---- watchapp companion (needs an `appmessage:<uuid>` grant) ---------------------------------

    def _request(self, method, params, on_result=None):
        rid = next(self._ids)
        if on_result:
            self._pending[rid] = on_result
        self._send({"jsonrpc": "2.0", "id": rid, "method": method, "params": params})

    def _request_e(self, method, params, done):
        """A request whose done(res) also gets an error reply, as {"error": {...}}."""
        rid = next(self._ids)
        self._pending[rid] = done
        self._want_err.add(rid)
        self._send({"jsonrpc": "2.0", "id": rid, "method": method, "params": params})

    @staticmethod
    def _error_of(res, fallback):
        if "error" not in res:
            return ""
        return (res["error"] or {}).get("message") or fallback

    def register_app(self, app_uuid):
        """Arm inbound AppMessages from the watchapp `app_uuid` — they arrive via on_app_message."""
        self._request("registerApp", {"uuid": app_uuid})

    def send_app_message(self, app_uuid, data, on_result=None):
        """Send an AppMessage to the watchapp. `data` is {int_key: u8(...)/i32(...)/cstr(...)/...}.
        on_result(str) receives "ack" / "nack" / "timeout" / "error"."""
        self._request("sendAppMessage", {"uuid": app_uuid, "data": {str(k): v for k, v in data.items()}},
                      (lambda res: on_result(res.get("result"))) if on_result else None)

    def launch_app(self, app_uuid):
        self._request("launchApp", {"uuid": app_uuid})

    def stop_app(self, app_uuid):
        self._request("stopApp", {"uuid": app_uuid})

    def keep_awake(self, why, max_ms, on_token=None):
        """Keep the machine out of suspend for up to max_ms (at most 60000) while this extension works.
        on_token(str) gets the hold's token, or "" when the host refused or doesn't support it."""
        def done(res):
            token = "" if "error" in res else res.get("token", "")
            if "error" in res:
                self.log("keepAwake refused: %r" % (res["error"],))
            if on_token:
                on_token(token)
        rid = next(self._ids)
        self._pending[rid] = done
        self._want_err.add(rid)
        self._send({"jsonrpc": "2.0", "id": rid, "method": "keepAwake",
                    "params": {"why": why, "maxMs": int(max_ms)}})

    def release(self, token):
        """End a keep_awake hold (unknown or expired tokens are fine)."""
        if token:
            self._request("release", {"token": token})

    def add_todo(self, title, due="", note="", on_result=None):
        """Save a to-do in the host's to-do list (calendar.todos). due is "", "YYYY-MM-DD",
        "YYYY-MM-DDTHH:MM" (the host's local time) or the same with an offset (that instant). on_result(status, problem, err) gets "saved", or "queued" (kept by
        the host and sent later; problem is why, "" when the server wasn't reachable, "the calendar is being
        synchronized" for a local file a sync holds: written once it is over), or err ("off": no list
        chosen)."""
        def done(res):
            if not on_result:
                return
            err = self._error_of(res, "addTodo failed")
            if err:
                on_result("", "", err)
            else:
                on_result(res.get("status", ""), res.get("problem", ""), "")
        params = {"title": title}
        if due:
            params["due"] = due
        if note:
            params["note"] = note
        self._request_e("addTodo", params, done)

    def reply_to_displayed(self, text, at=None, on_result=None):
        """Reply text to the notification the watch showed at `at` (a datetime with a zone, default now),
        whichever source it came from, as a wrist reply would. on_result(result, title, err) gets "sent"
        (title: that notification's title), "none" (nothing on screen then, or the host's
        notification.window_state is off), "not_replyable", "failed" or "unsupported", or err."""
        def done(res):
            if not on_result:
                return
            err = self._error_of(res, "replyToDisplayed failed")
            if err:
                on_result("", "", err)
            else:
                on_result(res.get("result", ""), res.get("title", ""), "")
        params = {"text": text}
        if at is not None:
            params["at"] = at.isoformat()
        self._request_e("replyToDisplayed", params, done)

    def can_reply_to_displayed(self, on_result, at=None):
        """Whether reply_to_displayed at `at` (a datetime with a zone, default now) would reach the
        notification's owner: one is on screen then and has a Reply action. It asks nothing of the owner.
        Always False unless the host's notification.window_state is on. on_result(replyable, err); a host
        older than it answers err "method not found: canReplyToDisplayed"."""
        def done(res):
            err = self._error_of(res, "canReplyToDisplayed failed")
            on_result(False if err else bool(res.get("replyable")), err)
        params = {}
        if at is not None:
            params["at"] = at.isoformat()
        self._request_e("canReplyToDisplayed", params, done)

    def list_plugins(self, on_result):
        """List the host's plugins: on_result(plugins, err) gets a list of {uuid, kind, name, description,
        sources: [{category, item, properties, multiple}], actions: [{name, description?, parameters?,
        targets?, destructive?}]}, or err ("off": the host's plugins.enabled is off)."""
        def done(res):
            err = self._error_of(res, "listPlugins failed")
            on_result(None if err else res.get("plugins", []), err)
        self._request_e("listPlugins", {}, done)

    def read_plugin(self, category, item, on_result, plugin=None, properties=None):
        """Read one source (category/item) as the host, from the plugin the user prefers for it unless plugin
        (a uuid) names another. on_result(envelope, err) gets the SourceEnvelope dict ({pluginUuid,
        instances: [{instanceId, properties}]}), or err ("off", "notfound: …", "error: …"). Up to 15 s."""
        params = {"category": category, "item": item}
        if plugin:
            params["plugin"] = plugin
        if properties:
            params["properties"] = list(properties)
        def done(res):
            err = self._error_of(res, "readPlugin failed")
            on_result(None if err else res.get("envelope"), err)
        self._request_e("readPlugin", params, done)

    def invoke_plugin(self, plugin, action, args=None, on_result=None):
        """Run a plugin's action as the host. The host trusts the extension: ask the user first for anything
        they didn't do themselves. on_result(ok, text, code, err): ok and the plugin's text, or not ok with its
        code and message, or err ("off", "notfound: …", "error: …")."""
        params = {"plugin": plugin, "action": action}
        if args is not None:
            params["args"] = args
        def done(res):
            if not on_result:
                return
            err = self._error_of(res, "invokePlugin failed")
            if err:
                on_result(False, "", "", err)
            elif res.get("ok"):
                on_result(True, res.get("text", ""), "", "")
            else:
                on_result(False, res.get("message", ""), res.get("code", ""), "")
        self._request_e("invokePlugin", params, done)

    def add_reminder(self, title, at, note="", on_result=None):
        """A timeline pin titled title with a reminder at `at` (a datetime with a zone); note is its body. The
        same title and moment replace the same pin. on_result(item_id, err)."""
        params = {"title": title, "at": at.isoformat()}
        if note:
            params["note"] = note
        def done(res):
            if not on_result:
                return
            err = self._error_of(res, "addReminder failed")
            on_result("" if err else res.get("itemId", ""), err)
        self._request_e("addReminder", params, done)

    def install_pbw(self, path, on_result=None):
        """Sideload a .pbw onto the watch. on_result(bool) receives success."""
        self._request("installPbw", {"path": path},
                      (lambda res: on_result(res.get("ok"))) if on_result else None)

    # ---- run loop -------------------------------------------------------------------------------

    def run(self, name, capabilities=("notify",), egress=(), canned_reply_defaults=()):
        """Block reading stdin and dispatching to the on_* handlers until stoandl closes the pipe."""
        for line in sys.stdin:
            line = line.strip()
            if not line:
                continue
            try:
                msg = json.loads(line)
            except ValueError:
                self.log("ignoring non-JSON line: %r" % line[:200])
                continue
            method = msg.get("method")
            if method == "initialize":
                p = msg.get("params", {})
                self.config = p.get("config", {})
                self.granted = p.get("granted", [])
                self.watch = p.get("watch", {})
                self._send({"jsonrpc": "2.0", "id": msg["id"], "result": {
                    "name": name,
                    "protocolVersion": 1,
                    "capabilities": list(capabilities),
                    "egress": list(egress),
                    "cannedReplyDefaults": list(canned_reply_defaults),
                }})
                if self.on_initialize:
                    self.on_initialize()
            elif method == "onWatchConnected":
                if self.on_watch_connected:
                    self.on_watch_connected()
            elif method == "onAction":
                p = msg.get("params", {})
                if self.on_action:
                    self.on_action(p.get("itemId"), p.get("action"))
            elif method == "onReply":
                p = msg.get("params", {})
                if self.on_reply:
                    self.on_reply(p.get("itemId"), p.get("text"))
            elif method == "onDismiss":
                p = msg.get("params", {})
                if self.on_dismiss:
                    self.on_dismiss(p.get("itemId"))
            elif method == "onDisplayed":
                p = msg.get("params", {})
                if self.on_displayed:
                    self.on_displayed(p.get("itemId"))
            elif method == "onAppMessage":
                p = msg.get("params", {})
                if self.on_app_message:
                    # Untag the typed dict {key: {"t":..,"v":..}} → {int_key: value}.
                    data = {int(k): tv.get("v") for k, tv in (p.get("data") or {}).items()}
                    self.on_app_message(p.get("uuid"), p.get("transactionId"), data)
            elif method == "shutdown":
                break
            elif method is None and "result" in msg:
                cb = self._pending.pop(msg.get("id"), None)
                self._want_err.discard(msg.get("id"))
                if cb:
                    cb(msg["result"])
            elif method is None and "error" in msg:
                cb = self._pending.pop(msg.get("id"), None)
                if cb and msg.get("id") in self._want_err:
                    cb({"error": msg["error"]})
                else:
                    self.log("request %s failed: %r" % (msg.get("id"), msg["error"]))
                self._want_err.discard(msg.get("id"))
