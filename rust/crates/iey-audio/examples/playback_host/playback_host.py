"""Measure a standalone, muted Rust player while no client JVM is alive."""
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
import select
import subprocess
import tempfile
import threading
import time
import wave


RUST = Path(__file__).resolve().parents[4]


def measure(folder, second):
    subprocess.run(['javac', '-d', folder, Path(__file__).with_name('PlaybackClient.java')], check=True)
    with wave.open(str(folder / 'first.wav'), 'wb') as audio:
        audio.setparams((2, 2, 44100, 0, 'NONE', ''))
        audio.writeframes(bytes(5 * 44100 * 4))

    def client(command, expected):
        reply = subprocess.check_output(['java', '-cp', folder, 'PlaybackClient', 'control', command],
                                        cwd=folder, text=True, timeout=10).strip()
        print(command, reply)
        if not reply.startswith(expected + ' '):
            raise RuntimeError(f'expected {expected}, got {reply}')
        return int(reply.split()[-1])

    def footprint():
        report = subprocess.check_output(['vmmap', '-summary', str(host.pid)], text=True, timeout=15)
        print(next(line for line in report.splitlines() if line.startswith('Physical footprint:')))

    binary = RUST / 'target/release/examples/playback_host'
    with subprocess.Popen([binary, 'control', 'first.wav', second], cwd=folder,
                          stdout=subprocess.PIPE, text=True) as host:
        try:
            if not select.select([host.stdout], [], [], 15)[0] or host.stdout.readline().strip() != 'ready':
                raise RuntimeError('audio host did not start')
            client('?', '0 Playing')
            footprint()
            time.sleep(6)
            footprint()
            if client('?', '1 Playing') <= 0:
                raise RuntimeError('second track did not advance')
            paused = client('p', '1 Paused')
            time.sleep(1)
            if abs(client('?', '1 Paused') - paused) > 50:
                raise RuntimeError('position advanced while paused')
            client('r', '1 Playing')
            time.sleep(2)
            footprint()
            if client('?', '1 Playing') < paused + 1500:
                raise RuntimeError('playback did not resume')
            subprocess.run(['java', '-cp', folder, 'PlaybackClient', 'control', 'q'],
                           cwd=folder, check=True, timeout=10)
            if host.wait(timeout=5) != 0:
                raise RuntimeError('audio host failed on exit')
        finally:
            if host.poll() is None:
                host.kill()


class Track(BaseHTTPRequestHandler):
    def do_GET(self):
        self.send_response(200)
        self.send_header('Content-Type', 'audio/mpeg')
        self.send_header('Content-Length', str(len(self.server.audio)))
        self.end_headers()
        try:
            self.wfile.write(self.server.audio)
        except (BrokenPipeError, ConnectionResetError):
            # Explicit quit closes a partially consumed stream.
            return


if __name__ == '__main__':
    subprocess.run(['cargo', 'build', '--locked', '--release', '-p', 'iey-audio', '--example',
                    'playback_host'], cwd=RUST, check=True)
    with tempfile.TemporaryDirectory() as directory, HTTPServer(('127.0.0.1', 0), Track) as server:
        server.audio = subprocess.check_output(['ffmpeg', '-v', 'error', '-f', 'lavfi', '-i',
                                                'anullsrc=r=44100:cl=stereo', '-t', '45', '-b:a',
                                                '320k', '-f', 'mp3', 'pipe:1'])
        threading.Thread(target=server.serve_forever, daemon=True).start()
        try:
            measure(Path(directory), f'http://127.0.0.1:{server.server_port}/second.mp3')
        finally:
            server.shutdown()
