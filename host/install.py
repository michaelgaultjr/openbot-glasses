#!/usr/bin/env python3
"""Install as the same Linux user that runs the OpenBot AppImage. No sudo required."""
import argparse, os, pathlib, secrets, shutil, subprocess
p=argparse.ArgumentParser()
p.add_argument('--bind',default='127.0.0.1',help='Host interface: loopback for reverse proxy, or a LAN/VPN IP')
p.add_argument('--automation-dir',default=str(pathlib.Path.home()/'.config/OpenBot/automation'))
p.add_argument('--port',type=int,default=8787)
args=p.parse_args()
if not 1<=args.port<=65535: p.error('invalid port')
node=shutil.which('node')
if not node or int(subprocess.check_output([node,'--version'],text=True).strip().split('.')[0][1:])<22:
    p.error('Install Node.js 22 or later before running this installer.')
base=pathlib.Path.home()/'.local/share/openbot-glasses';base.mkdir(parents=True,exist_ok=True,mode=0o700)
shutil.copy2(pathlib.Path(__file__).with_name('server.mjs'),base/'server.mjs')
config=pathlib.Path.home()/'.config/openbot-glasses';config.mkdir(parents=True,exist_ok=True,mode=0o700)
token=config/'token'
if not token.exists():
    fd=os.open(token,os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
    with os.fdopen(fd,'w') as f:f.write(secrets.token_urlsafe(32)+'\n')
os.chmod(token,0o600)
def quote(value):
    if '\n' in value or '\r' in value: raise ValueError('Newlines are not allowed in settings')
    return '"'+value.replace('\\','\\\\').replace('"','\\"').replace('%','%%')+'"'
unit=f'''[Unit]
Description=OpenBot Glasses host bridge
After=network-online.target

[Service]
Type=simple
ExecStart={quote(node)} {quote(str(base/'server.mjs'))}
Environment={quote('BRIDGE_TOKEN_FILE='+str(token))}
Environment={quote('OPENBOT_AUTOMATION_DIR='+args.automation_dir)}
Environment={quote('BRIDGE_BIND='+args.bind)}
Environment={quote('BRIDGE_PORT='+str(args.port))}
Restart=on-failure
RestartSec=5
NoNewPrivileges=true
PrivateTmp=true
UMask=0077

[Install]
WantedBy=default.target
'''
units=pathlib.Path.home()/'.config/systemd/user';units.mkdir(parents=True,exist_ok=True)
(units/'openbot-glasses.service').write_text(unit)
subprocess.run(['systemctl','--user','daemon-reload'],check=True)
subprocess.run(['systemctl','--user','enable','--now','openbot-glasses.service'],check=True)
print(f'Installed. Host URL: http://{args.bind}:{args.port}')
print(f'Pairing token file: {token}')
print('Display that file locally and paste its contents into the Android app. Do not post it to GitHub.')
print('For access outside your LAN, use a VPN or a valid HTTPS reverse proxy.')
