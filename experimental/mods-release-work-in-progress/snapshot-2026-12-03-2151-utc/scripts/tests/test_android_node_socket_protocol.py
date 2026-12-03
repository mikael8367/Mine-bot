import json
import shutil
import socket
import subprocess
import tempfile
import unittest
from pathlib import Path


PROJECT_ROOT = Path(__file__).resolve().parents[2]
ENGINE_SRC = PROJECT_ROOT / "engine" / "src"


@unittest.skipUnless(shutil.which("node"), "Node.js is not installed")
class AndroidNodeSocketProtocolTests(unittest.TestCase):
    def test_real_entrypoint_authenticates_emits_ready_and_roundtrips_jsonl(self):
        with tempfile.TemporaryDirectory() as temporary:
            project = Path(temporary)
            (project / "src").mkdir()
            (project / "node_modules" / "mineflayer").mkdir(parents=True)
            shutil.copy2(ENGINE_SRC / "android-main.mjs", project / "src" / "android-main.mjs")
            shutil.copy2(ENGINE_SRC / "jsonl-input.mjs", project / "src" / "jsonl-input.mjs")
            (project / "src" / "engine.mjs").write_text(
                "export function createEngine({ emit }) { return { maxLineBytes: 65536, "
                "async handle(request) { return { echo: request.value }; }, async shutdown() {} }; }\n"
                "export function errorPayload() { return { code: 'TEST_ERROR' }; }\n",
                encoding="utf-8",
            )
            (project / "node_modules" / "mineflayer" / "package.json").write_text(
                '{"name":"mineflayer","version":"0.0.0","type":"module",'
                '"exports":"./index.js"}\n', encoding="utf-8")
            (project / "node_modules" / "mineflayer" / "index.js").write_text(
                "export function createBot() { throw new Error('not used in protocol test'); }\n",
                encoding="utf-8",
            )

            token = "A" * 43
            server = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
            server.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 0)
            server.bind(("127.0.0.1", 0))
            server.listen(1)
            server.settimeout(5)
            process = subprocess.Popen(
                [shutil.which("node"), str(project / "src" / "android-main.mjs"),
                 str(server.getsockname()[1]), token],
                cwd=project, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True,
            )
            try:
                connection, _ = server.accept()
                with connection:
                    connection.settimeout(5)
                    stream = connection.makefile("rwb")
                    hello = json.loads(stream.readline().decode("utf-8"))
                    self.assertEqual(hello, {"type": "hello", "token": token})
                    stream.write(b'{"type":"hello_ack"}\n')
                    stream.flush()

                    ready = json.loads(stream.readline().decode("utf-8"))
                    self.assertEqual(ready, {"type": "bridge", "state": "ready"})
                    stream.write(b'{"id":"req1","value":"hello"}\n')
                    stream.flush()
                    response = json.loads(stream.readline().decode("utf-8"))
                    self.assertEqual(response, {
                        "type": "response", "id": "req1", "ok": True,
                        "result": {"echo": "hello"},
                    })

                    connection.shutdown(socket.SHUT_WR)
                    self.assertEqual(stream.readline(), b"")
                    stream.close()
                self.assertEqual(process.wait(timeout=7), 0, process.stderr.read())
            finally:
                server.close()
                if process.poll() is None:
                    process.kill()
                    process.wait(timeout=2)
                if process.stdout:
                    process.stdout.close()
                if process.stderr:
                    process.stderr.close()


if __name__ == "__main__":
    unittest.main()
