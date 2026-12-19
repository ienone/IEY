"""Stage a read-only snapshot for one account. Flutter checks the account ID before use."""
import json
import os
from pathlib import Path
import plistlib
import tempfile

home = Path.home()
library = home / 'Library'
source = library / 'Application Support/studio.iey/playback'
target = library / 'Containers/studio.iey.music.flutter/Data/Library/Application Support/studio.iey.music.flutter'
queues = [file for file in source.glob('*.queue') if file.stem.isdecimal()]
if len(queues) != 1 or not target.is_dir():
    raise SystemExit('需要一个已登录的 CMP 队列和已启动过的 Flutter 版。')
file = queues[0]
checkpoint = json.loads(file.read_bytes())
cursor = checkpoint['initial']
if file.with_suffix('.position').exists():
    saved = json.loads(file.with_suffix('.position').read_bytes())
    if checkpoint['revision'] == saved['revision']:
        cursor = saved['head']


def track(row):
    return dict(id=row['id'], title=row['name'], artist=' / '.join(row['artists']),
                artistId=next((a['id'] for a in row.get('artistRefs', []) if a.get('id')), None),
                album=row['album'], albumId=row.get('albumId'), cover=row.get('coverUrl'),
                duration=row['durationMs'])


def online(row):
    return 0 < row['id'] < 2**62


rows = checkpoint['queue']['tracks']
slot = cursor.get('queueIndex', -1)
if not 0 <= slot < len(rows) or rows[slot]['id'] != cursor['songId']:
    slot = next((i for i, song in enumerate(rows) if song['id'] == cursor['songId']), -1)
snapshot = dict(queue=[], recent=[], days={})
if slot >= 0 and online(rows[slot]):
    snapshot.update(queue=[track(row) for row in rows if online(row)],
                    position=cursor['positionMs'], index=sum(map(online, rows[:slot])))
history = file.with_suffix('.history')
if history.exists():
    for event in json.loads(history.read_bytes()).get('plays', [])[:100]:
        if online(event['track']):
            snapshot['recent'].append(dict(track(event['track']), count=event.get('localPlays', 1),
                                           at=event.get('playedAtMs'), seconds=event.get('heardSeconds', 0)))
prefs = library / 'Preferences/studio.iey.listening.plist'
if prefs.exists():
    days = plistlib.loads(prefs.read_bytes())['/studio/iey/listening/']
    snapshot['days'] = {k[4:]: int(v) for k,v in days.items() if k.startswith('day.')}
with tempfile.NamedTemporaryFile(mode='w', dir=target) as tmp:
    json.dump(snapshot, tmp)
    tmp.flush()
    os.link(tmp.name, target / ('import-' + file.stem + '.json'))
print('已暂存在线队列、本机播放记录和每日时长。')
