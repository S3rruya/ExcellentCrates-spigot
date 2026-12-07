"""Prepare a fresh loopback-only fixture from a Folia distribution and exact plugin jars."""
from pathlib import Path
import argparse
import hashlib
import json
import os
import shutil
import socket
import subprocess
import sys
import uuid

from fixtures import prepare


def offline_op(name):
    digest = hashlib.md5(('OfflinePlayer:' + name).encode()).digest()
    return {'uuid': str(uuid.UUID(bytes=digest, version=3)), 'name': name, 'level': 4, 'bypassesPlayerLimit': False}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('distribution', type=Path)
    parser.add_argument('destination', type=Path)
    parser.add_argument('packet_library', nargs='?', type=Path)
    parser.add_argument('--port', type=int, default=29763)
    args = parser.parse_args()
    source = args.distribution.resolve()
    lab = args.destination.resolve()
    if lab.name != 'lab' or lab.exists():
        parser.error('choose a new directory named lab')
    if 'eula=true' not in (source/'eula.txt').read_text(encoding='utf-8').splitlines():
        parser.error('the source distribution requires an accepted Minecraft EULA')
    with socket.socket() as sock:
        sock.bind(('127.0.0.1', args.port))
    project = Path(__file__).resolve().parents[1]
    jar = next(p for p in (project/'target').glob('ExcellentCrates-*.jar') if not p.name.endswith('-sources.jar'))
    deps = [source/'plugins/nightcore-2.16.6.jar', source/'plugins/PlaceholderAPI-2.12.2.jar',
            args.packet_library or source/'plugins/packetevents-spigot-2.11.2.jar', jar]
    jdk = Path(os.environ['JAVA_HOME'])
    for dep in deps:
        if not dep.is_file():
            parser.error(f'missing plugin {dep.name}')
    lab.mkdir(parents=True)
    for folder in ['libraries','versions','cache']:
        if (source/folder).is_dir():
            shutil.copytree(source/folder,lab/folder)
    for filename in ['server.jar', 'eula.txt']:
        shutil.copy2(source/filename,lab/filename)
    generator = {'biome':'minecraft:plains', 'layers':[{'block':'minecraft:bedrock','height':1},
                 {'block':'minecraft:stone','height':2},{'block':'minecraft:grass_block','height':1}]}
    props = {'server-ip':'127.0.0.1', 'server-port':args.port, 'query.port':args.port, 'level-name':'labcrates',
             'level-type':'minecraft:flat', 'generator-settings':json.dumps(generator,separators=(',',':')), 'generate-structures':'false',
             'online-mode':'false','enforce-secure-profile':'false','spawn-protection':0,'view-distance':4,'simulation-distance':3,
             'gamemode':'creative','difficulty':'peaceful','allow-flight':'true','enable-rcon':'false','enable-query':'false',
             'pause-when-empty-seconds':-1,'max-players':16}
    (lab/'server.properties').write_text(''.join(f'{k}={v}\n' for k,v in props.items()), encoding='utf-8')
    (lab/'ops.json').write_text(json.dumps([offline_op(n) for n in ['CrateLabA','CrateLabB']]), encoding='utf-8')
    (lab/'config').mkdir()
    (lab/'config/paper-global.yml').write_text('_version: 31\nthreaded-regions:\n  threads: 3\n',encoding='utf-8')
    (lab/'plugins').mkdir()
    for dep in deps:
        shutil.copy2(dep,lab/'plugins'/dep.name)
    prepare(lab)
    subprocess.run([sys.executable,str(project/'lab/build_probe.py'),str(lab),str(jdk)],check=True)


if __name__ == '__main__':
    main()
