import argparse
import contextlib
import io
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest

from install import SERVICE, effective_environment, install


def args(**values):
    return argparse.Namespace(**{'bind': None, 'port': None, 'automation_dir': None, **values})


class Systemd:
    """Only systemd is simulated; node actually validates the staged server source."""
    def __init__(self, environment='BRIDGE_BIND=127.0.0.1 BRIDGE_PORT=8787', pid=0):
        self.environment = environment
        self.pid = pid
        self.calls = []

    def __call__(self, command, **options):
        self.calls.append(command)
        if command[0] != 'systemctl':
            return subprocess.run(command, **options)
        output = ''
        if 'MainPID' in command:
            output = str(self.pid)
        elif 'Environment' in command:
            output = self.environment
        return subprocess.CompletedProcess(command, 0, output, '')


class InstallerTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.home = Path(self.temp.name)
        self.source = self.home / 'checkout/server.mjs'
        self.source.parent.mkdir()
        self.source.write_text('console.log("old code");\n')
        self.unit = self.home / '.config/systemd/user' / SERVICE
        self.base = self.home / '.local/share/openbot-glasses'
        self.token = self.home / '.config/openbot-glasses/token'
        self.node = shutil.which('node')

    def run_install(self, systemd, settings=None):
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            install(settings or args(), home=self.home, source=self.source, node=self.node, run=systemd)
        return output.getvalue()

    def test_repeat_install_preserves_8788_token_profile_and_loads_new_code(self):
        systemd = Systemd('BRIDGE_BIND=10.10.100.100 BRIDGE_PORT=8788')
        profile = str(self.home / 'custom OpenBot/automation')
        self.run_install(systemd, args(bind='10.10.100.100', port=8788, automation_dir=profile))
        unit_before = self.unit.read_bytes()
        token_before = self.token.read_bytes()
        self.assertIn(b'BRIDGE_PORT=8788', unit_before)
        self.assertIn(profile.encode(), unit_before)
        self.source.write_text('console.log("new code");\n')
        output = self.run_install(systemd)
        self.assertEqual(unit_before, self.unit.read_bytes())
        self.assertEqual(token_before, self.token.read_bytes())
        self.assertEqual(self.source.read_bytes(), (self.base / 'server.mjs').read_bytes())
        self.assertIn('old code', (self.base / 'server.mjs.previous').read_text())
        self.assertIn('http://10.10.100.100:8788', output)
        self.assertNotIn(token_before.decode().strip(), output)
        self.assertEqual(2, systemd.calls.count(['systemctl', '--user', 'restart', SERVICE]))

    def test_existing_lan_override_and_custom_token_are_untouched(self):
        self.unit.parent.mkdir(parents=True)
        original = '[Service]\nEnvironment="BRIDGE_PORT=8787"\nEnvironmentFile=/custom/bridge.env\n'
        self.unit.write_text(original)
        dropin = self.unit.parent / (SERVICE + '.d') / 'lan.conf'
        dropin.parent.mkdir()
        network = '[Service]\nEnvironment="BRIDGE_BIND=10.10.100.100"\nEnvironment="BRIDGE_PORT=8788"\n'
        dropin.write_text(network)
        custom = self.home / 'custom-token'
        custom.write_text('existing-private-credential')
        systemd = Systemd(f'BRIDGE_BIND=10.10.100.100 BRIDGE_PORT=8788 BRIDGE_TOKEN_FILE={custom}')
        output = self.run_install(systemd)
        self.assertEqual(original, self.unit.read_text())
        self.assertEqual(network, dropin.read_text())
        self.assertEqual('existing-private-credential', custom.read_text())
        self.assertFalse(self.token.exists())
        self.assertIn('http://10.10.100.100:8788', output)

    def test_explicit_flags_override_only_requested_settings(self):
        self.run_install(Systemd(), args(bind='10.10.100.100', port=8788))
        original = self.unit.read_bytes()
        dropin_dir = self.unit.parent / (SERVICE + '.d')
        dropin_dir.mkdir()
        lan = dropin_dir / 'lan.conf'
        lan.write_text('[Service]\nEnvironment="BRIDGE_PORT=8788"\n')
        self.run_install(Systemd('BRIDGE_BIND=10.10.100.100 BRIDGE_PORT=8789'), args(port=8789))
        installer = dropin_dir / 'zz-openbot-glasses-installer.conf'
        setting = installer.read_bytes()
        self.assertIn(b'BRIDGE_PORT=8789', setting)
        self.assertNotIn(b'BRIDGE_BIND=', setting)
        self.assertNotIn(b'BRIDGE_TOKEN_FILE=', setting)
        self.assertEqual(original, self.unit.read_bytes())
        self.assertIn('8788', lan.read_text())
        self.run_install(Systemd('BRIDGE_BIND=10.10.100.100 BRIDGE_PORT=8789'))
        self.assertEqual(setting, installer.read_bytes())

    def test_bad_code_cannot_replace_working_installation(self):
        self.run_install(Systemd(), args(port=8788))
        paths = [self.unit, self.token, self.base / 'server.mjs']
        before = [p.read_bytes() for p in paths]
        self.source.write_text('this is not valid JavaScript!')
        systemd = Systemd()
        with self.assertRaises(subprocess.CalledProcessError):
            self.run_install(systemd, args(port=9999))
        self.assertEqual(before, [p.read_bytes() for p in paths])
        self.assertFalse(any(c[0] == 'systemctl' for c in systemd.calls))

    def test_fresh_install_defaults_are_loopback_and_8787(self):
        self.run_install(Systemd())
        text = self.unit.read_text()
        self.assertIn('BRIDGE_BIND=127.0.0.1', text)
        self.assertIn('BRIDGE_PORT=8787', text)
        self.assertGreaterEqual(len(self.token.read_text().strip()), 32)
        self.assertEqual(0o600, self.token.stat().st_mode & 0o777)

    @unittest.skipUnless(Path('/proc').exists(), 'Linux process environment test')
    def test_report_uses_running_environment_over_base_unit_defaults(self):
        environment = {**os.environ, 'BRIDGE_BIND': '10.10.100.100', 'BRIDGE_PORT': '8788', 'UNRELATED_SECRET': 'never report'}
        process = subprocess.Popen([sys.executable, '-c', 'import time; print("ready", flush=True); time.sleep(30)'],
                                   env=environment, stdout=subprocess.PIPE, text=True)
        try:
            self.assertEqual('ready', process.stdout.readline().strip())
            result = effective_environment(Systemd('BRIDGE_PORT=8787', process.pid))
            self.assertEqual('8788', result['BRIDGE_PORT'])
            self.assertEqual('10.10.100.100', result['BRIDGE_BIND'])
            self.assertNotIn('UNRELATED_SECRET', result)
        finally:
            process.terminate()
            process.wait(timeout=5)
            process.stdout.close()


if __name__ == '__main__':
    unittest.main()
