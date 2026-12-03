"""Small stdlib policy tests; FakeBridge stands in for Android/runtime callbacks.

These are deliberately not an Android instrumentation test. Source assertions tie the
policy cases to the guarded branches in the Java implementation.
"""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
SERVICE = (ROOT / "app/src/main/java/com/mikael/minebot/BotRuntimeService.java").read_text()
BRIDGE = (ROOT / "app/src/main/java/com/mikael/minebot/BotRuntimeBridge.java").read_text()
NODE = (ROOT / "app/src/main/java/com/mikael/minebot/NodeBotRuntimeBridge.java").read_text()


class FakeBridge:
    def __init__(self):
        self.alive = False
        self.listener = None

    def requires_foreground_ownership(self):
        return self.alive

    def die(self):
        self.alive = False
        if self.listener:
            self.listener()


class StubService:
    """Exercise lifecycle policy with a fake bridge and confirmed/uncertain callbacks."""
    def __init__(self, bridge):
        self.bridge = bridge
        self.bridge.listener = self.on_runtime_dead
        self.runs = {}
        self.host_requested = False
        self.shutting_down = False
        self.stopped = False

    def start_pending(self, profile, handle):
        if profile in self.runs:
            return False
        self.runs[profile] = {"handle": handle, "unknown": True}
        return True

    def event(self, profile, code):
        if code == "RUNTIME_STOPPED":
            self.runs.pop(profile, None)
            self.stop_if_idle()

    def stop_all(self):
        self.host_requested = False
        self.shutting_down = True
        self.stop_if_idle()

    def on_runtime_dead(self):
        self.stop_if_idle()

    def stop_if_idle(self):
        if self.runs:
            return
        if self.bridge.requires_foreground_ownership():
            self.shutting_down = False
            return
        if not self.host_requested:
            self.stopped = True


class RuntimeLifecycleStubTests(unittest.TestCase):
    def test_stop_all_keeps_node_owner_and_allows_next_session(self):
        bridge = FakeBridge()
        bridge.alive = True
        service = StubService(bridge)
        service.runs["p1"] = {"handle": object(), "unknown": False}
        service.stop_all()
        self.assertFalse(service.stopped)
        service.event("p1", "RUNTIME_STOPPED")
        self.assertFalse(service.stopped)
        self.assertFalse(service.shutting_down)
        self.assertTrue(service.start_pending("p2", object()))

    def test_dead_runtime_releases_idle_service(self):
        bridge = FakeBridge()
        bridge.alive = True
        service = StubService(bridge)
        service.stop_all()
        self.assertFalse(service.stopped)
        bridge.die()
        self.assertTrue(service.stopped)

    def test_ambiguous_start_remains_managed_until_confirmed_terminal(self):
        bridge = FakeBridge()
        bridge.alive = True
        service = StubService(bridge)
        handle = object()
        self.assertTrue(service.start_pending("profile", handle))
        self.assertFalse(service.start_pending("profile", object()))
        service.event("profile", "RUNTIME_STOP_UNCONFIRMED")
        self.assertIn("profile", service.runs)
        self.assertIs(service.runs["profile"]["handle"], handle)
        service.event("profile", "RUNTIME_STOPPED")
        self.assertNotIn("profile", service.runs)
        self.assertFalse(service.stopped)

    def test_java_source_uses_the_tested_fail_closed_policy(self):
        idle = SERVICE.split("private void stopIfIdle()", 1)[1].split("private void stopForegroundCompat()", 1)[0]
        self.assertLess(idle.index("runtimeRequiresForegroundOwnership()"), idle.index("stopSelfResult"))
        self.assertIn("return runtimeStarted && !runtimeDead;", NODE)
        self.assertIn("run.handle = pending.getHandle();", SERVICE)
        self.assertIn('if ("RUNTIME_STOPPED".equals(event)', SERVICE)
        self.assertIn("default boolean requiresForegroundOwnership() { return false; }", BRIDGE)
        self.assertIn('"RUNTIME_STOP_UNCONFIRMED"', NODE)
        self.assertIn('"BOT_NOT_FOUND".equals(error.optString("code", ""))', NODE)
        unconfirmed_stop = NODE.split('if (!stopped && !session.terminal.get())', 1)[1].split('});', 1)[0]
        self.assertNotIn("discardFailedStart(session)", unconfirmed_stop)
        promotion = SERVICE.split("promoteToForeground();", 1)[1].split(
            "if (ACTION_START.equals(action))", 1)[0]
        self.assertIn("boolean ownerNeeded = !runs.isEmpty() || runtimeRequiresForegroundOwnership();", promotion)
        self.assertLess(promotion.index("if (!ownerNeeded)"), promotion.index("stopSelfResult(startId)"))


if __name__ == "__main__":
    unittest.main(verbosity=2)
