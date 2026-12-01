#!/usr/bin/env python3
"""Install or update the bridge as the Linux user running OpenBot. No sudo required."""
import argparse
import os
import pathlib
import secrets
import shlex
import shutil
import subprocess
import tempfile

SERVICE = 'openbot-glasses.service'
REPORT_KEYS = {'BRIDGE_BIND', 'BRIDGE_PORT', 'BRIDGE_TOKEN_FILE', 'OPENBOT_AUTOMATION_DIR',
               'BRIDGE_TLS_CERT', 'BRIDGE_TLS_KEY'}


def quote(value):
    value = str(value)
    if any(c in value for c in '\n\r\0'):
        raise ValueError('Newlines and NUL are not allowed in settings')
    return '"' + value.replace('\\', '\\\\').replace('"', '\\"').replace('%', '%%') + '"'


def atomic_write(path, content, mode=0o600):
    path.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as output:
        staged = pathlib.Path(output.name)
        try:
            output.write(content)
            output.flush()
            os.fsync(output.fileno())
            os.chmod(staged, mode)
            os.replace(staged, path)
        finally:
            staged.unlink(missing_ok=True)


def selected_environment(text):
    result = {}
    for item in shlex.split(text):
        key, separator, value = item.partition('=')
        if separator and key in REPORT_KEYS:
            result[key] = value
    return result


def effective_environment(run):
    # /proc includes EnvironmentFile and drop-in overrides; systemctl Environment alone may not.
    try:
        pid = int(run(['systemctl', '--user', 'show', SERVICE, '-p', 'MainPID', '--value'],
                      check=True, capture_output=True, text=True).stdout.strip())
        if pid > 0:
            entries = pathlib.Path(f'/proc/{pid}/environ').read_bytes().split(b'\0')
            selected = {key: value for entry in entries
                        for key, separator, value in [entry.decode(errors='replace').partition('=')]
                        if separator and key in REPORT_KEYS}
            if selected:
                return selected
    except (OSError, ValueError, subprocess.CalledProcessError):
        pass
    result = run(['systemctl', '--user', 'show', SERVICE, '-p', 'Environment', '--value'],
                 check=True, capture_output=True, text=True)
    return selected_environment(result.stdout)


def install(args, home=None, source=None, node=None, run=subprocess.run):
    home = pathlib.Path(home) if home is not None else pathlib.Path.home()
    source = pathlib.Path(source) if source is not None else pathlib.Path(__file__).with_name('server.mjs')
    node = node or shutil.which('node')
    if not node:
        raise ValueError('Install Node.js 22 or later before running this installer.')
    version = run([node, '--version'], check=True, capture_output=True, text=True).stdout.strip()
    if int(version.split('.')[0].lstrip('v')) < 22:
        raise ValueError('Install Node.js 22 or later before running this installer.')
    # Validate code/settings before touching a working installation.
    run([node, '--check', str(source)], check=True, capture_output=True, text=True)
    if args.port is not None and not 1 <= args.port <= 65535:
        raise ValueError('Port must be between 1 and 65535.')
    for value in (args.bind, args.automation_dir):
        if value is not None:
            quote(value)
            if not value.strip():
                raise ValueError('Settings must not be blank.')

    base = home / '.local/share/openbot-glasses'
    config = home / '.config/openbot-glasses'
    units = home / '.config/systemd/user'
    unit = units / SERVICE
    target = base / 'server.mjs'
    token = config / 'token'
    updating = unit.exists()
    overrides = {key: str(value) for key, value in (
        ('BRIDGE_BIND', args.bind), ('BRIDGE_PORT', args.port),
        ('OPENBOT_AUTOMATION_DIR', args.automation_dir)) if value is not None}

    if updating:
        # The existing unit, token, LAN/port drop-ins, TLS and allowlist settings are authoritative.
        # Only explicitly supplied flags change settings, through an installer-owned late drop-in.
        if overrides:
            dropin = units / (SERVICE + '.d') / 'zz-openbot-glasses-installer.conf'
            previous = dropin.read_text() if dropin.exists() else ''
            addition = '\n[Service]\n' + ''.join(f'Environment={quote(k + "=" + v)}\n' for k, v in overrides.items())
            atomic_write(dropin, (previous + addition).encode())
    else:
        config.mkdir(parents=True, exist_ok=True, mode=0o700)
        if not token.exists():
            fd = os.open(token, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
            with os.fdopen(fd, 'w') as output:
                output.write(secrets.token_urlsafe(32) + '\n')
        os.chmod(token, 0o600)
        settings = {
            'BRIDGE_TOKEN_FILE': str(token),
            'OPENBOT_AUTOMATION_DIR': str(home / '.config/OpenBot/automation'),
            'BRIDGE_BIND': '127.0.0.1', 'BRIDGE_PORT': '8787', **overrides}
        content = f'''[Unit]
Description=OpenBot Glasses host bridge
After=network-online.target

[Service]
Type=simple
ExecStart={quote(node)} {quote(target)}
''' + ''.join(f'Environment={quote(k + "=" + v)}\n' for k, v in settings.items()) + '''Restart=on-failure
RestartSec=5
NoNewPrivileges=true
PrivateTmp=true
UMask=0077

[Install]
WantedBy=default.target
'''
        atomic_write(unit, content.encode())

    base.mkdir(parents=True, exist_ok=True, mode=0o700)
    if target.exists():
        atomic_write(base / 'server.mjs.previous', target.read_bytes())
    atomic_write(target, source.read_bytes())
    run(['systemctl', '--user', 'daemon-reload'], check=True)
    run(['systemctl', '--user', 'enable', SERVICE], check=True)
    # enable --now does not restart an already running service. Always load the new server code.
    run(['systemctl', '--user', 'restart', SERVICE], check=True)
    run(['systemctl', '--user', 'is-active', '--quiet', SERVICE], check=True)
    environment = effective_environment(run)
    host = environment.get('BRIDGE_BIND', '127.0.0.1')
    port = environment.get('BRIDGE_PORT', '8787')
    scheme = 'https' if environment.get('BRIDGE_TLS_CERT') and environment.get('BRIDGE_TLS_KEY') else 'http'
    if ':' in host and not host.startswith('['):
        host = f'[{host}]'
    print(f'{"Updated" if updating else "Installed"} and restarted. Host URL: {scheme}://{host}:{port}')
    print(f'Pairing token file: {environment.get("BRIDGE_TOKEN_FILE", str(token))}')
    if updating:
        print('Existing pairing token and service configuration preserved; explicit flags override only their settings.')
    else:
        print('Display the token file locally and paste it into the Android app.')
    return environment


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--bind', help='Change bind address; new installs default to 127.0.0.1')
    parser.add_argument('--automation-dir', help='Change OpenBot automation directory; updates preserve the current profile')
    parser.add_argument('--port', type=int, help='Change port; new installs default to 8787, updates preserve the current port')
    try:
        install(parser.parse_args())
    except (OSError, ValueError, subprocess.CalledProcessError) as error:
        parser.exit(1, f'Install/update failed: {error}\n')


if __name__ == '__main__':
    main()
