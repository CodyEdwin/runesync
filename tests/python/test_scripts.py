"""The local start/stop/status scripts work end to end."""

from __future__ import annotations

import json
import os
import socket
import subprocess
import tempfile
import unittest
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


def free_port() -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


class ScriptLifecycleTests(unittest.TestCase):
    def test_start_status_and_stop(self):
        port = free_port()
        with tempfile.TemporaryDirectory() as tmp:
            env = dict(os.environ)
            env.update(
                {
                    "RUNEPROGRESS_DATA_DIR": tmp,
                    "RUNEPROGRESS_PORT": str(port),
                    "RUNEPROGRESS_HOST": "127.0.0.1",
                    "RUNEPROGRESS_SYNC_KEY": "",
                    "PATH": os.environ.get("PATH", ""),
                }
            )
            # Empty env var should be treated as "no override".
            env.pop("RUNEPROGRESS_SYNC_KEY")
            try:
                before = subprocess.run(["sh", str(ROOT / "scripts/status.sh")], env=env, capture_output=True, text=True, timeout=10)
                self.assertNotEqual(before.returncode, 0)
                self.assertIn("not running", before.stdout.lower())

                start = subprocess.run(["sh", str(ROOT / "scripts/start.sh")], env=env, capture_output=True, text=True, timeout=30)
                self.assertEqual(start.returncode, 0, start.stderr + start.stdout)
                self.assertIn(f"http://127.0.0.1:{port}", start.stdout)
                pidfile = Path(tmp) / "runeprogress.pid"
                self.assertTrue(pidfile.is_file())

                with urllib.request.urlopen(f"http://127.0.0.1:{port}/api/health", timeout=3) as response:
                    health = json.load(response)
                self.assertEqual(health["status"], "ok")
                self.assertEqual(health["profiles"], 2)

                config_path = Path(tmp) / "config.json"
                self.assertTrue(config_path.is_file())
                self.assertEqual(oct(config_path.stat().st_mode & 0o777), "0o600")
                config = json.loads(config_path.read_text())
                self.assertGreaterEqual(len(config["syncKey"]), 24)

                with urllib.request.urlopen(f"http://127.0.0.1:{port}/Bakerisbeter", timeout=3) as response:
                    self.assertEqual(response.status, 200)
                    self.assertIn(b"RuneProgress", response.read())

                again = subprocess.run(["sh", str(ROOT / "scripts/start.sh")], env=env, capture_output=True, text=True, timeout=15)
                self.assertEqual(again.returncode, 0, again.stderr)
                self.assertIn("already running", again.stdout)

                status = subprocess.run(["sh", str(ROOT / "scripts/status.sh")], env=env, capture_output=True, text=True, timeout=10)
                self.assertEqual(status.returncode, 0, status.stderr + status.stdout)
                self.assertIn("running", status.stdout)
                self.assertIn("database ok", status.stdout)

                stop = subprocess.run(["sh", str(ROOT / "scripts/stop.sh")], env=env, capture_output=True, text=True, timeout=15)
                self.assertEqual(stop.returncode, 0, stop.stderr + stop.stdout)
                self.assertFalse(pidfile.exists())
                after = subprocess.run(["sh", str(ROOT / "scripts/status.sh")], env=env, capture_output=True, text=True, timeout=10)
                self.assertNotEqual(after.returncode, 0)
            finally:
                subprocess.run(["sh", str(ROOT / "scripts/stop.sh")], env=env, capture_output=True, text=True, timeout=15)
                # Defensive cleanup if the pidfile was already removed but the process survived.
                for pid_file in (Path(tmp) / "runeprogress.pid",):
                    if pid_file.exists():
                        try:
                            os.kill(int(pid_file.read_text().strip()), 9)
                        except Exception:
                            pass


if __name__ == "__main__":
    unittest.main()
